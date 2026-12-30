/*
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package io.trino.managedstats;

import com.google.common.io.Resources;
import io.airlift.log.Logger;
import io.airlift.units.Duration;
import io.trino.Session;
import io.trino.connector.CatalogHandle;
import io.trino.managedstats.ManagedStatisticsObjectManager.Blocked;
import io.trino.managedstats.ManagedStatisticsObjectManager.Change;
import io.trino.managedstats.ManagedStatisticsObjectManager.ChangeResult;
import io.trino.managedstats.ManagedStatisticsObjectManager.Pending;
import io.trino.managedstats.ManagedStatisticsObjectManager.Target;
import io.trino.managedstats.ManagedStatisticsScope.ObjectVersion;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;
import io.trino.managedstats.PostgresManagedStatisticsStore.Batch;
import io.trino.managedstats.PostgresManagedStatisticsStore.Measurement;
import io.trino.managedstats.PostgresManagedStatisticsStore.PublishResult;
import io.trino.managedstats.PostgresManagedStatisticsStore.Snapshot;
import io.trino.security.AllowAllAccessControl;
import io.trino.spi.QueryId;
import io.trino.spi.connector.ConnectorTableHandle;
import io.trino.spi.connector.ManagedStatisticsBinding;
import io.trino.spi.connector.ManagedStatisticsBinding.Source;
import io.trino.spi.connector.ManagedStatisticsTarget;
import io.trino.spi.connector.ManagedStatisticsTarget.ColumnBinding;
import io.trino.spi.connector.SchemaTableName;
import io.trino.spi.security.Identity;
import io.trino.transaction.TransactionId;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static io.trino.managedstats.ManagedStatisticsScope.Operation.MAINTAIN;
import static io.trino.managedstats.ManagedStatisticsScope.Operation.READ;
import static io.trino.server.security.TestingVerifiedAuthentication.verifiedAuthentication;
import static io.trino.spi.type.BigintType.BIGINT;
import static io.trino.testing.TestingSession.testSessionBuilder;
import static io.trino.testing.assertions.Assert.assertEventually;
import static java.lang.System.nanoTime;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.ZoneOffset.UTC;
import static java.util.concurrent.Executors.newFixedThreadPool;
import static java.util.concurrent.Executors.newSingleThreadExecutor;
import static java.util.concurrent.TimeUnit.NANOSECONDS;
import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;
import static org.junit.jupiter.api.parallel.ExecutionMode.SAME_THREAD;

@TestInstance(PER_CLASS)
@Execution(SAME_THREAD)
public class TestPostgresManagedStatisticsStore
{
    private static final Logger log = Logger.get(TestPostgresManagedStatisticsStore.class);
    private static final Instant COLLECTED = Instant.parse("2026-12-13T00:01:02.123456Z");

    private final PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:18");
    private static final List<Target> ITEM = List.of(new Target("mysql", Optional.of("tpch"), Optional.of("item")));
    private Authorized original;
    private ScopeKey writer;
    private PostgresManagedStatisticsStore store;

    @BeforeAll
    void setUp(@TempDir Path directory)
            throws Exception
    {
        postgres.start();
        store = new PostgresManagedStatisticsStore(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
        try (Connection connection = open();
                Statement statement = connection.createStatement()) {
            log.info("PostgreSQL %s, JDBC %s", connection.getMetaData().getDatabaseProductVersion(), connection.getMetaData().getDriverVersion());
            assertThat(connection.getMetaData().getDatabaseMajorVersion()).isEqualTo(18);
            statement.execute(Resources.toString(Resources.getResource("managedstats/001-row-count.sql"), UTF_8));
            statement.execute(Resources.toString(Resources.getResource("managedstats/002-object-lifecycle.sql"), UTF_8));
        }
        original = authorized(directory, "W", "tenant-1", "version-1", "mysql", "tpch", "item", "load-1", 1);
    }

    @AfterAll
    void tearDown()
    {
        postgres.close();
    }

    @BeforeEach
    void clearTable()
            throws SQLException
    {
        try (Connection connection = open();
                Statement statement = connection.createStatement()) {
            statement.execute("TRUNCATE managed_stats.current_table_stats, managed_stats.object_state");
        }
        writer = original.key(store.objects().register(List.of(original.scope())));
    }

    @Test
    void testLateInsertAfterCleanup(@TempDir Path directory)
            throws Exception
    {
        ScopeKey tenant = key(directory, "W", "tenant-2", "version-1");
        Measurement delayed = measurement(10);
        Measurement first = measurement(20);
        Measurement other = new Measurement(store.reserveBatch(tenant), COLLECTED, 30);
        assertThat(store.publish(first)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.publish(other)).isEqualTo(PublishResult.PUBLISHED);
        Map<ScopeKey, Snapshot> before = store.readPublished(List.of(writer, tenant));
        assertThat(before).hasSize(2);
        Change change = beginChange();
        assertThat(store.readPublished(List.of(writer, tenant))).isEmpty();
        assertThat(store.confirmBatch(other)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.objects().cleanInvalidated(writer.version().objectId(), 1)).isOne();
        assertThat(store.objects().cleanInvalidated(writer.version().objectId(), 1)).isOne();
        assertThat(store.objects().cleanInvalidated(writer.version().objectId(), 1)).isZero();
        assertThat(current()).isEmpty();
        complete(change);
        assertThat(store.publish(delayed)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.publish(first)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.confirmBatch(delayed)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(current()).isEmpty();
        assertThat(before.get(writer).measurement()).isEqualTo(first);
        assertThat(store.readPublished(List.of(writer, tenant))).isEmpty();
        log.info("T20-1/2/5/6 load=%s old=%s change=%s delayed=%s result=INVALIDATED rows=0", writer.dataEpoch(), writer.version(), change, delayed.batch().id());
    }

    @Test
    void testSameNameRecreated(@TempDir Path directory)
            throws Exception
    {
        Measurement delayed = measurement(10);
        assertThat(store.publish(measurement(20))).isEqualTo(PublishResult.PUBLISHED);
        Change drop = beginChange();
        store.objects().completeChange(drop, Map.of(writer.version().objectId(), List.of()));
        assertThat(store.objects().resolve(original.scope())).isEmpty();
        ObjectVersion next = store.objects().register(List.of(original.scope()));
        assertThat(next.objectId()).isEqualTo(writer.version().objectId());
        assertThat(next.objectEpoch()).isGreaterThan(writer.version().objectEpoch());
        ScopeKey recreated = key(directory, "R", "tenant-1", "version-1");
        assertThat(recreated).isNotEqualTo(writer);
        assertThat(store.readPublished(List.of(recreated, writer))).isEmpty();
        long last = lastGeneration();
        assertThatThrownBy(() -> store.reserveBatch(writer)).isInstanceOf(SQLException.class).hasMessageContaining("INVALIDATED");
        assertThat(lastGeneration()).isEqualTo(last);
        Measurement fresh = new Measurement(store.reserveBatch(original.key(next)), COLLECTED, 0);
        assertThat(store.publish(fresh)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.publish(delayed)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.objects().cleanInvalidated(next.objectId(), 100)).isOne();
        assertThat(store.readPublished(List.of(writer, recreated))).containsOnlyKeys(recreated);
        assertThat(store.readPublished(List.of(recreated)).get(recreated).measurement()).isEqualTo(fresh);
        log.info("T17/T20-4 old=%s drop=%s new=%s late=%s active=%s rows=0", writer.version(), drop, next, delayed.batch().id(), fresh.batch().id());
    }

    @Test
    void testControlMissing()
            throws SQLException
    {
        Measurement value = measurement(20);
        long last = lastGeneration();
        // Remove an unreferenced registration in the isolated fixture to simulate missing evidence.
        try (Connection observer = open(); Statement statement = observer.createStatement()) {
            assertThat(statement.executeUpdate("DELETE FROM managed_stats.object_state")).isOne();
        }
        assertThatThrownBy(() -> store.reserveBatch(writer)).isInstanceOf(SQLException.class).hasMessageContaining("UNKNOWN");
        assertThat(store.publish(value)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(store.readPublished(List.of(writer))).isEmpty();
        assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(store.objects().resolve(original.scope())).isEmpty();
        assertThat(current()).isEmpty();
        assertThat(lastGeneration()).isEqualTo(last);
    }

    private long lastGeneration()
            throws SQLException
    {
        try (Connection observer = open(); Statement statement = observer.createStatement();
                ResultSet result = statement.executeQuery("SELECT last_value FROM managed_stats.collection_generation")) {
            assertThat(result.next()).isTrue();
            return result.getLong(1);
        }
    }

    private Change beginChange()
    {
        return (Change) store.objects().beginChange("cluster-1", ITEM);
    }

    private void complete(Change change)
            throws SQLException
    {
        store.objects().completeChange(change, Map.of(writer.version().objectId(), List.of(original.scope())));
    }

    @Test
    @Timeout(25)
    void testPublishRacesInvalidation()
            throws Exception
    {
        race(true);
        writer = original.key(store.objects().resolve(original.scope()).orElseThrow());
        race(false);
    }

    private void race(boolean publishFirst)
            throws Exception
    {
        Measurement value = measurement(123);
        CountDownLatch locked = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        AtomicInteger owner = new AtomicInteger();
        PostgresManagedStatisticsStore paused = new PostgresManagedStatisticsStore(_ -> interceptCommit(open(), connection -> {
            try (Statement statement = connection.createStatement(); ResultSet result = statement.executeQuery("SELECT pg_backend_pid()")) {
                assertThat(result.next()).isTrue();
                owner.set(result.getInt(1));
            }
            locked.countDown();
            try {
                assertThat(release.await(4, SECONDS)).isTrue();
            }
            catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new SQLException(e);
            }
            connection.commit();
        }));
        try (ExecutorService executor = newFixedThreadPool(2)) {
            Future<PublishResult> publish;
            Future<ChangeResult> invalidate;
            try {
                if (publishFirst) {
                    publish = executor.submit(() -> paused.publish(value));
                    assertThat(locked.await(3, SECONDS)).isTrue();
                    invalidate = executor.submit(() -> store.objects().beginChange("cluster-1", ITEM));
                }
                else {
                    invalidate = executor.submit(() -> paused.objects().beginChange("cluster-1", ITEM));
                    assertThat(locked.await(3, SECONDS)).isTrue();
                    publish = executor.submit(() -> store.publish(value));
                }
                // Observe the actual waiter and blocker from a third connection. Neither the
                // uncommitted version nor the in-flight invalidation may leak through a read.
                try (Connection observer = open(); PreparedStatement waiters = observer.prepareStatement(
                        "SELECT pid FROM pg_locks WHERE NOT granted AND ? = ANY(pg_blocking_pids(pid))")) {
                    waiters.setInt(1, owner.get());
                    assertEventually(new Duration(2, SECONDS), () -> {
                        try (ResultSet result = waiters.executeQuery()) {
                            assertThat(result.next()).isTrue();
                            log.info("T20-3 publishFirst=%s holder=%s waiter=%s load=%s version=%s batch=%s",
                                    publishFirst,
                                    owner.get(),
                                    result.getInt(1),
                                    writer.dataEpoch(),
                                    writer.version(),
                                    value.batch().id());
                        }
                    });
                }
                assertThat(store.objects().resolve(original.scope())).contains(writer.version());
                assertThat(store.readPublished(List.of(writer))).isEmpty();
            }
            finally {
                release.countDown();
            }
            Change change = (Change) invalidate.get(5, SECONDS);
            PublishResult result = publish.get(5, SECONDS);
            assertThat(result).isEqualTo(publishFirst ? PublishResult.PUBLISHED : PublishResult.INVALIDATED);
            assertThat(current()).isEqualTo(publishFirst ? Optional.of(value) : Optional.empty());
            assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.INVALIDATED);
            assertThat(store.readPublished(List.of(writer))).isEmpty();
            assertReleased();
            complete(change);
            assertThat(store.objects().resolve(original.scope()).orElseThrow().objectEpoch()).isEqualTo(writer.version().objectEpoch() + 1);
            log.info("T20-3 publishFirst=%s result=%s DDL=%s fresh reader missed old key", publishFirst, result, change);
        }
    }

    private void assertReleased()
            throws SQLException
    {
        try (Connection observer = open(); Statement statement = observer.createStatement()) {
            assertEventually(new Duration(2, SECONDS), () -> {
                try (ResultSet result = statement.executeQuery(
                        """
                        SELECT count(*) FROM pg_stat_activity WHERE datname = current_database()
                        AND backend_type = 'client backend' AND pid <> pg_backend_pid()
                        """)) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isZero();
                }
            });
            log.info("Independent PostgreSQL observer found zero other client backends");
        }
    }

    @Test
    void testFailedDdl()
            throws SQLException
    {
        Measurement first = measurement(20);
        assertThat(store.publish(first)).isEqualTo(PublishResult.PUBLISHED);
        AtomicInteger sourceCalls = new AtomicInteger();
        for (boolean committed : List.of(false, true)) {
            ManagedStatisticsObjectManager unreliable = new PostgresManagedStatisticsStore(_ -> interceptCommit(open(), connection -> {
                if (committed) {
                    connection.commit();
                }
                else {
                    connection.rollback();
                }
                throw new SQLException("Lost invalidation acknowledgement");
            })).objects();
            ChangeResult result = unreliable.beginChange("cluster-1", ITEM);
            if (result instanceof Change) {
                sourceCalls.incrementAndGet();
            }
            assertThat(result).isInstanceOf(Blocked.class);
            assertThat(sourceCalls.get()).isZero();
            assertReleased();
            List<Pending> pending = store.objects().pendingChanges("cluster-1");
            if (!committed) {
                assertThat(pending).isEmpty();
                assertThat(store.confirmBatch(first)).isEqualTo(PublishResult.PUBLISHED);
                continue;
            }
            Change change = pending.getFirst().change();
            assertThat(change.operationId()).isEqualTo(((Blocked) result).operationId());
            assertThat(store.confirmBatch(first)).isEqualTo(PublishResult.INVALIDATED);
            store.objects().quarantine(change);
            assertThat(store.objects().resolve(original.scope())).isEmpty();
            store.objects().reconcile(change, Map.of(writer.version().objectId(), List.of(original.scope())));
            log.info("T21 lost acknowledgement sourceCalls=%s recovered=%s", sourceCalls.get(), change);
        }
        // Source outcome is known, but the final registration rolls back. It must stay fenced.
        Change next = beginChange();
        ManagedStatisticsObjectManager failing = new PostgresManagedStatisticsStore(_ -> interceptCommit(open(), connection -> {
            connection.rollback();
            throw new SQLException("Final registration failed");
        })).objects();
        assertThatThrownBy(() -> failing.completeChange(next, Map.of(writer.version().objectId(), List.of(original.scope()))))
                .isInstanceOf(SQLException.class).hasMessageContaining("Final registration failed");
        assertThat(store.objects().pendingChanges("cluster-1")).containsExactly(new Pending(next, false));
        assertThat(store.objects().resolve(original.scope())).isEmpty();
        assertThat(store.readPublished(List.of(writer))).isEmpty();
        assertReleased();
        log.info("T20-7 final registration failed, isolated=%s", next);
    }

    @Test
    void testUnknownDuringChange()
            throws SQLException
    {
        Measurement value = measurement(20);
        long last = lastGeneration();
        PublishResult result = publishWithoutReceipt(value, connection -> {
            connection.commit();
            store.objects().quarantine(beginChange());
        });
        assertThat(result).isEqualTo(PublishResult.INVALIDATED);
        assertThat(current()).contains(value);
        assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(lastGeneration()).isEqualTo(last);
        assertThat(store.readPublished(List.of(writer))).isEmpty();
        assertReleased();
    }

    @Test
    void testReenableAfterDdl(@TempDir Path directory)
            throws Exception
    {
        Measurement delayed = measurement(1);
        store.publish(measurement(2));
        Authorized other = authorized(directory, "W", "tenant-1", "version-1", "mysql", "tpch", "item", "load-2", 1);
        assertThat(store.objects().resolve(other.scope())).isEmpty();
        assertThatThrownBy(() -> store.reserveBatch(other.key(writer.version()))).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> store.objects().register(List.of(other.scope()))).isInstanceOf(SQLException.class);
        // Before re-enabling a frozen catalog the administrator must explicitly retire old bindings.
        Change disabled = beginChange();
        store.objects().completeChange(disabled, Map.of(writer.version().objectId(), List.of()));
        ObjectVersion reloaded = store.objects().register(List.of(other.scope()));
        assertThat(reloaded.objectId()).isEqualTo(writer.version().objectId());
        assertThat(reloaded.objectEpoch()).isGreaterThan(writer.version().objectEpoch());
        assertThat(store.objects().resolve(original.scope())).isEmpty();
        ScopeKey fresh = other.key(reloaded);
        assertThat(store.readPublished(List.of(writer, fresh))).isEmpty();
        assertThat(store.publish(delayed)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.publish(new Measurement(store.reserveBatch(fresh), COLLECTED, 3))).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.readPublished(List.of(writer, fresh))).containsOnlyKeys(fresh);
    }

    @Test
    void testSwitchSource(@TempDir Path directory)
            throws Exception
    {
        Measurement delayed = measurement(10);
        Authorized switched = authorized(directory, "W", "tenant-1", "version-1", "mysql", "tpch", "item", "load-1", 2);
        assertThat(store.objects().resolve(switched.scope())).isEmpty();
        assertThatThrownBy(() -> store.objects().register(List.of(switched.scope()))).isInstanceOf(SQLException.class);
        Change change = beginChange();
        assertThatThrownBy(() -> store.objects().completeChange(change, Map.of(writer.version().objectId(), List.of(switched.scope()))))
                .isInstanceOf(SQLException.class);
        store.objects().completeChange(change, Map.of(writer.version().objectId(), List.of()));
        ObjectVersion version = store.objects().register(List.of(switched.scope()));
        assertThat(version.objectId()).isNotEqualTo(writer.version().objectId());
        assertThat(store.objects().resolve(original.scope())).isEmpty();
        ScopeKey fresh = switched.key(version);
        assertThat(store.publish(delayed)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.publish(new Measurement(store.reserveBatch(fresh), COLLECTED, 1))).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.readPublished(List.of(writer, fresh))).containsOnlyKeys(fresh);
        log.info("T20-8 source switch old=%s late=%s change=%s new=%s", writer.version(), delayed.batch().id(), change, version);
    }

    @Test
    void testSchema()
            throws SQLException
    {
        try (Connection connection = open();
                Statement statement = connection.createStatement();
                ResultSet tables = statement.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema = 'managed_stats' ORDER BY table_name")) {
            assertThat(tables.next()).isTrue();
            assertThat(tables.getString(1)).isEqualTo("current_table_stats");
            assertThat(tables.next()).isTrue();
            assertThat(tables.getString(1)).isEqualTo("object_state");
            assertThat(tables.next()).isFalse();
        }

        try (Connection connection = open();
                PreparedStatement insert = connection.prepareStatement(
                        """
                        INSERT INTO managed_stats.current_table_stats (scope_key, generation, batch_id, collected_at, row_count, object_id, object_epoch)
                        VALUES (?, nextval('managed_stats.collection_generation'), 'manual', ?, ?, ?, ?)
                        RETURNING scope_key, generation, collected_at, published_at, row_count
                        """)) {
            insert.setBytes(1, writer.encoded());
            insert.setObject(2, COLLECTED.atOffset(UTC));
            insert.setLong(3, 0);
            insert.setObject(4, writer.version().objectId());
            insert.setLong(5, writer.version().objectEpoch());
            try (ResultSet result = insert.executeQuery()) {
                assertThat(result.next()).isTrue();
                assertThat(result.getBytes("scope_key")).isEqualTo(writer.encoded());
                assertThat(result.getLong("generation")).isPositive();
                assertThat(result.getObject("collected_at", OffsetDateTime.class).toInstant()).isEqualTo(COLLECTED);
                assertThat(result.getObject("published_at", OffsetDateTime.class)).isNotNull();
                assertThat(result.getLong("row_count")).isZero();
            }
            assertThatThrownBy(insert::execute).isInstanceOf(SQLException.class).hasMessageContaining("duplicate key");
        }
    }

    @Test
    void testConstraints()
            throws SQLException
    {
        try (Connection connection = open();
                PreparedStatement insert = connection.prepareStatement(
                        """
                        INSERT INTO managed_stats.current_table_stats (scope_key, generation, batch_id, collected_at, row_count, object_id, object_epoch)
                        VALUES (?, ?, ?, ?, ?, ?, ?)
                        """)) {
            insert.setObject(6, writer.version().objectId());
            insert.setLong(7, writer.version().objectEpoch());
            List<Object> valid = List.of(writer.encoded(), 1L, "manual", COLLECTED.atOffset(UTC), 18_000L);
            for (int index = 0; index < valid.size(); index++) {
                insert.setObject(index + 1, valid.get(index));
            }
            for (int index = 0; index < valid.size(); index++) {
                insert.setObject(index + 1, null);
                assertThatThrownBy(insert::execute).isInstanceOf(SQLException.class).hasMessageContaining("not-null constraint");
                insert.setObject(index + 1, valid.get(index));
            }
            insert.setLong(5, -1);
            assertThatThrownBy(insert::execute).isInstanceOf(SQLException.class).hasMessageContaining("check constraint");
            insert.setLong(5, 18_000);
            assertThat(insert.executeUpdate()).isEqualTo(1);
        }
    }

    @Test
    void testAtomicRollback()
            throws SQLException
    {
        Measurement first = measurement(0);
        Measurement second = measurement(18_000);
        try (Connection connection = open();
                Statement statement = connection.createStatement()) {
            // Throw after the row has been written, before the transaction can commit.
            statement.execute(
                    """
                    CREATE FUNCTION managed_stats.reject_write() RETURNS trigger LANGUAGE plpgsql AS $$
                    BEGIN
                        RAISE EXCEPTION 'injected failure';
                    END
                    $$;
                    CREATE TRIGGER reject_write AFTER INSERT OR UPDATE ON managed_stats.current_table_stats
                    FOR EACH ROW EXECUTE FUNCTION managed_stats.reject_write()
                    """);
            try {
                assertThatThrownBy(() -> store.publish(first)).isInstanceOf(SQLException.class).hasMessageContaining("injected failure");
                assertThat(current()).isEmpty();
                statement.execute("ALTER TABLE managed_stats.current_table_stats DISABLE TRIGGER reject_write");
                assertThat(store.publish(first)).isEqualTo(PublishResult.PUBLISHED);
                statement.execute("ALTER TABLE managed_stats.current_table_stats ENABLE TRIGGER reject_write");
                assertThatThrownBy(() -> store.publish(second)).isInstanceOf(SQLException.class).hasMessageContaining("injected failure");
                assertThat(current()).contains(first);
            }
            finally {
                statement.execute("DROP FUNCTION managed_stats.reject_write() CASCADE");
            }
        }

        // Replaying the original reservation is safe after a known rollback.
        PostgresManagedStatisticsStore paused = new PostgresManagedStatisticsStore(_ -> interceptCommit(open(), connection -> {
            assertThat(connection.getTransactionIsolation()).isEqualTo(Connection.TRANSACTION_READ_COMMITTED);
            assertThat(connection.getAutoCommit()).isFalse();
            assertThat(current()).contains(first);
            connection.commit();
        }));
        assertThat(paused.publish(second)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(current()).contains(second);
    }

    @Test
    void testDuplicateAndConflict()
            throws SQLException
    {
        Measurement first = measurement(18_000);
        assertThat(store.publish(first)).isEqualTo(PublishResult.PUBLISHED);
        Instant published = publishedAt();
        assertThat(store.publish(first)).isEqualTo(PublishResult.DUPLICATE);
        assertThat(publishedAt()).isEqualTo(published);

        Batch batch = first.batch();
        assertThatThrownBy(() -> new Batch(writer, batch.generation() + 1, batch.id())).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new Measurement(batch, COLLECTED, -1)).isInstanceOf(IllegalArgumentException.class);
        for (Measurement conflicting : List.of(
                new Measurement(batch, COLLECTED, 1),
                new Measurement(batch, COLLECTED.plusSeconds(1), 18_000),
                new Measurement(new Batch(writer, batch.generation(), batch.generation() + ":" + UUID.randomUUID()), COLLECTED, 18_000))) {
            assertThatThrownBy(() -> store.publish(conflicting)).isInstanceOf(SQLException.class).hasMessageContaining("Conflicting");
        }
        assertThat(current()).contains(first);
        assertThat(publishedAt()).isEqualTo(published);
    }

    @Test
    void testOlderBatchFinishesLast()
            throws Exception
    {
        Measurement older = measurement(10);
        Measurement newer = measurement(20);
        assertThat(newer.batch().generation()).isGreaterThan(older.batch().generation());
        assertThat(publishConcurrently(newer, older)).isEqualTo(PublishResult.SUPERSEDED);
        assertThat(store.publish(older)).isEqualTo(PublishResult.SUPERSEDED);
        assertThat(current()).contains(newer);
    }

    @Test
    void testConcurrentRetry()
            throws Exception
    {
        Measurement value = measurement(0);
        assertThat(publishConcurrently(value, value)).isEqualTo(PublishResult.DUPLICATE);
        assertThat(current()).contains(value);
    }

    private PublishResult publishConcurrently(Measurement winner, Measurement delayed)
            throws Exception
    {
        CountDownLatch written = new CountDownLatch(1);
        try (ExecutorService executor = newSingleThreadExecutor()) {
            Future<PublishResult> competing = executor.submit(() -> {
                assertThat(written.await(5, SECONDS)).isTrue();
                return store.publish(delayed);
            });
            PostgresManagedStatisticsStore paused = new PostgresManagedStatisticsStore(_ -> interceptCommit(open(), connection -> {
                written.countDown();
                // Wait for PostgreSQL itself to confirm the second writer is blocked by this transaction.
                try (Statement statement = connection.createStatement()) {
                    assertEventually(new Duration(3, SECONDS), () -> {
                        try (ResultSet result = statement.executeQuery(
                                """
                                SELECT EXISTS (SELECT FROM pg_locks
                                WHERE NOT granted AND pg_backend_pid() = ANY(pg_blocking_pids(pid)))
                                """)) {
                            assertThat(result.next()).isTrue();
                            assertThat(result.getBoolean(1)).isTrue();
                        }
                    });
                }
                assertThat(current()).isEmpty();
                connection.commit();
            }));
            assertThat(paused.publish(winner)).isEqualTo(PublishResult.PUBLISHED);
            return competing.get(5, SECONDS);
        }
    }

    @Test
    void testLostAcknowledgement()
            throws SQLException
    {
        // Separate requests for the four outcomes. An unknown batch is never sent again.
        Measurement absent = measurement(0);
        Measurement first = measurement(1);
        Measurement second = measurement(2);
        Measurement overtaken = measurement(2);
        Measurement third = measurement(3);
        assertThat(publishWithoutReceipt(absent, Connection::rollback)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(store.confirmBatch(absent)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(current()).isEmpty();
        assertThat(publishWithoutReceipt(first, Connection::commit)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(current()).contains(first);
        // A prior version does not prove whether the in-flight commit will still become visible.
        assertThat(publishWithoutReceipt(second, connection -> {
            assertThat(current()).contains(first);
            connection.rollback();
        })).isEqualTo(PublishResult.UNKNOWN);
        assertThat(current()).contains(first);
        assertThat(store.confirmBatch(second)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(publishWithoutReceipt(overtaken, connection -> {
            connection.commit();
            assertThat(store.publish(third)).isEqualTo(PublishResult.PUBLISHED);
        })).isEqualTo(PublishResult.SUPERSEDED);
        assertThat(current()).contains(third);
    }

    private PublishResult publishWithoutReceipt(Measurement value, Commit action)
            throws SQLException
    {
        AtomicInteger opens = new AtomicInteger();
        AtomicInteger initialTimeout = new AtomicInteger();
        try (Connection original = open()) {
            PostgresManagedStatisticsStore unreliable = new PostgresManagedStatisticsStore(timeout -> {
                if (opens.incrementAndGet() == 1) {
                    initialTimeout.set(timeout);
                    return interceptCommit(original, connection -> {
                        action.run(connection);
                        throw new SQLException("Lost commit acknowledgement");
                    });
                }
                assertThat(original.isClosed()).isTrue();
                assertThat(timeout).isPositive().isLessThan(initialTimeout.get());
                log.info("T26 initial write budget=%s ms remaining confirmation budget=%s ms", initialTimeout.get(), timeout);
                return asReadOnlyConnection();
            });
            PublishResult result = unreliable.publish(value);
            assertThat(opens.get()).isEqualTo(2);
            return result;
        }
    }

    @Test
    void testConfirmationUnavailable()
            throws SQLException
    {
        Measurement value = measurement(18_000);
        AtomicInteger opens = new AtomicInteger();
        PostgresManagedStatisticsStore unavailable = new PostgresManagedStatisticsStore(_ -> {
            if (opens.incrementAndGet() == 1) {
                return interceptCommit(open(), connection -> {
                    connection.commit();
                    throw new SQLException("Lost commit acknowledgement");
                });
            }
            throw new SQLException("Confirmation unavailable");
        });
        assertThat(unavailable.publish(value)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(opens.get()).isEqualTo(2);
        assertThat(current()).contains(value);
        assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.PUBLISHED);
    }

    private Instant publishedAt()
            throws SQLException
    {
        try (Connection connection = open();
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT published_at FROM managed_stats.current_table_stats")) {
            assertThat(result.next()).isTrue();
            return result.getObject(1, OffsetDateTime.class).toInstant();
        }
    }

    @Test
    void testRoundTrip()
            throws SQLException
    {
        assertThat(store.readPublished(List.of(writer))).isEmpty();
        for (long rows : List.of(0L, 18_000L, Long.MAX_VALUE)) {
            long start = nanoTime();
            Batch batch = store.reserveBatch(writer);
            long reserved = nanoTime();
            Measurement value = new Measurement(batch, COLLECTED.plusNanos(789), rows);
            assertThat(value.collectedAt()).isEqualTo(COLLECTED);
            assertThat(store.publish(value)).isEqualTo(PublishResult.PUBLISHED);
            long committed = nanoTime();
            Map<ScopeKey, Snapshot> snapshots = store.readPublished(List.of(writer));
            long fetched = nanoTime();
            assertThat(snapshots).containsOnlyKeys(writer);
            assertThat(snapshots.get(writer)).isEqualTo(new Snapshot(value, publishedAt()));
            assertThat(current()).contains(value);
            assertThat(store.publish(value)).isEqualTo(PublishResult.DUPLICATE);
            log.info("T03 rows=%s reserve=%s us publish=%s us read=%s us",
                    rows,
                    NANOSECONDS.toMicros(reserved - start),
                    NANOSECONDS.toMicros(committed - reserved),
                    NANOSECONDS.toMicros(fetched - committed));
        }
    }

    @Test
    void testScopeIsolation(@TempDir Path directory)
            throws Exception
    {
        ScopeKey reader = key(directory, "R", "tenant-1", "version-1");
        ScopeKey other = key(directory, "X", "tenant-2", "version-1");
        ScopeKey stale = key(directory, "R", "tenant-1", "version-0");
        Measurement first = measurement(0);
        store.publish(first);
        Map<ScopeKey, Snapshot> cached = store.readPublished(List.of(writer));
        // Cache and SQL must agree for W, R, X, R, including a mapping change and a zero count.
        for (ScopeKey key : List.of(writer, reader, other, reader, stale)) {
            assertThat(store.readPublished(List.of(key)).get(key)).isEqualTo(cached.get(key));
        }
        assertThat(cached).containsOnlyKeys(reader);
        assertThat(cached).doesNotContainKeys(other, stale);
        assertThatThrownBy(cached::clear).isInstanceOf(UnsupportedOperationException.class);

        Measurement second = measurement(18_000);
        store.publish(second);
        assertThat(cached.get(reader).measurement()).isEqualTo(first);
        assertThat(store.readPublished(List.of(reader, writer, other, stale))).containsOnlyKeys(reader)
                .containsEntry(reader, new Snapshot(second, publishedAt()));
    }

    @Test
    void testMixedBatch(@TempDir Path directory)
            throws Exception
    {
        ScopeKey another = key(directory, "W", "tenant-2", "version-1");
        ScopeKey damaged = key(directory, "W", "tenant-3", "version-1");
        ScopeKey missing = key(directory, "W", "tenant-4", "version-1");
        Measurement zero = measurement(0);
        Measurement other = new Measurement(store.reserveBatch(another), COLLECTED, 18_000);
        store.publish(zero);
        store.publish(other);
        store.publish(new Measurement(store.reserveBatch(damaged), COLLECTED, 1));
        // Simulate an out-of-band write with a non-empty but incorrectly bound batch ID.
        try (Connection connection = open();
                PreparedStatement corrupt = connection.prepareStatement(
                        "UPDATE managed_stats.current_table_stats SET batch_id = 'wrong' WHERE scope_key = ?")) {
            corrupt.setBytes(1, damaged.encoded());
            assertThat(corrupt.executeUpdate()).isEqualTo(1);
        }
        AtomicInteger opens = new AtomicInteger();
        PostgresManagedStatisticsStore counting = new PostgresManagedStatisticsStore(timeout -> {
            assertThat(timeout).isBetween(1, 1000);
            opens.incrementAndGet();
            return open();
        });
        assertThat(counting.readPublished(List.of())).isEmpty();
        assertThatThrownBy(() -> counting.readPublished(List.of(writer), java.time.Duration.ZERO)).isInstanceOf(SQLTimeoutException.class);
        assertThat(opens.get()).isZero();
        Map<ScopeKey, Snapshot> values = counting.readPublished(List.of(writer, missing, damaged, another, writer));
        assertThat(opens.get()).isOne();
        assertThat(values).containsOnlyKeys(writer, another);
        assertThat(values.get(writer).measurement()).isEqualTo(zero);
        assertThat(values.get(another).measurement()).isEqualTo(other);
    }

    @Test
    void testMixedBatchWithInvalidUuid(@TempDir Path directory)
            throws Exception
    {
        ScopeKey damaged = key(directory, "W", "tenant-2", "version-1");
        Measurement valid = measurement(0);
        assertThat(store.publish(valid)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.publish(new Measurement(store.reserveBatch(damaged), COLLECTED, 18_000))).isEqualTo(PublishResult.PUBLISHED);
        corruptBatchUuid(damaged);

        Map<ScopeKey, Snapshot> values = store.readPublished(List.of(damaged, writer));
        assertThat(values).containsOnlyKeys(writer);
        assertThat(values.get(writer).measurement()).isEqualTo(valid);
    }

    @Test
    void testConfirmBatchWithInvalidUuid()
            throws SQLException
    {
        Measurement value = measurement(18_000);
        assertThat(store.publish(value)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.PUBLISHED);
        corruptBatchUuid(writer);
        assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.UNKNOWN);
    }

    private void corruptBatchUuid(ScopeKey key)
            throws SQLException
    {
        // Preserve the exact generation prefix so a prefix-only check cannot catch this corruption.
        try (Connection connection = open();
                PreparedStatement corrupt = connection.prepareStatement(
                        """
                        UPDATE managed_stats.current_table_stats
                        SET batch_id = generation::text || ':wrong' WHERE scope_key = ?
                        """)) {
            corrupt.setBytes(1, key.encoded());
            assertThat(corrupt.executeUpdate()).isEqualTo(1);
        }
    }

    @Test
    void testBatchIdFormat()
    {
        String uuid = "12345678-1234-4abc-8def-123456789abc";
        assertThat(new Batch(writer, 7, "7:" + uuid).id()).isEqualTo("7:" + uuid);
        for (String invalid : List.of(
                "7:wrong",
                "7:1-2-4000-8000-3",
                "7:12345678-1234-4abc-8def-123456789abz",
                "7:12345678-1234-1abc-8def-123456789abc",
                "7:12345678-1234-4abc-0def-123456789abc",
                "7:" + uuid + ":extra",
                "07:" + uuid,
                "8:" + uuid)) {
            assertThatThrownBy(() -> new Batch(writer, 7, invalid))
                    .as("batch ID %s", invalid)
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    private PostgresManagedStatisticsStore asRole(String setRole)
    {
        return new PostgresManagedStatisticsStore(_ -> {
            Connection connection = open();
            try (Statement statement = connection.createStatement()) {
                statement.execute(setRole);
                return connection;
            }
            catch (SQLException e) {
                connection.close();
                throw e;
            }
        });
    }

    @Test
    @Timeout(15)
    void testControlLockDeadline()
            throws Exception
    {
        Measurement value = measurement(15);
        long last = lastGeneration();
        try (Connection blocker = open(); Statement lock = blocker.createStatement(); ExecutorService executor = newFixedThreadPool(2)) {
            blocker.setAutoCommit(false);
            lock.execute("SELECT object_id FROM managed_stats.object_state FOR UPDATE");
            Future<Long> reserve = executor.submit(() -> {
                long start = nanoTime();
                assertThatThrownBy(() -> store.reserveBatch(writer))
                        .isInstanceOfSatisfying(SQLException.class, failure -> assertThat(failure.getSQLState()).isIn("57014", "08006"));
                return nanoTime() - start;
            });
            Future<Long> invalidate = executor.submit(() -> {
                long start = nanoTime();
                Blocked result = (Blocked) store.objects().beginChange("cluster-1", ITEM);
                assertThat(result.cause().getSQLState()).isIn("57014", "08006");
                return nanoTime() - start;
            });
            // No client cancellation or sleep is needed. PostgreSQL reports both lock waiters.
            assertEventually(new Duration(3, SECONDS), () -> {
                try (ResultSet result = lock.executeQuery("SELECT count(*) FROM pg_locks WHERE NOT granted AND locktype IN ('transactionid', 'tuple')")) {
                    assertThat(result.next()).isTrue();
                    assertThat(result.getInt(1)).isGreaterThanOrEqualTo(2);
                }
            });
            long failedReserve = reserve.get(6, SECONDS);
            long failedChange = invalidate.get(6, SECONDS);
            assertThat(failedReserve).isLessThanOrEqualTo(SECONDS.toNanos(5));
            assertThat(failedChange).isLessThanOrEqualTo(SECONDS.toNanos(5));
            log.info("T21 blocked reserve=%s ms invalidation=%s ms", NANOSECONDS.toMillis(failedReserve), NANOSECONDS.toMillis(failedChange));
            blocker.rollback();
        }
        assertReleased();
        assertThat(lastGeneration()).isEqualTo(last);
        assertThat(store.objects().pendingChanges("cluster-1")).isEmpty();
        assertThat(store.publish(value)).isEqualTo(PublishResult.PUBLISHED);
    }

    @Test
    void testLimitedWriter()
            throws SQLException
    {
        try (Connection owner = open(); Statement grant = owner.createStatement()) {
            grant.execute(
                    """
                    CREATE ROLE stats_writer NOLOGIN;
                    GRANT USAGE ON SCHEMA managed_stats TO stats_writer;
                    GRANT USAGE ON SEQUENCE managed_stats.collection_generation TO stats_writer;
                    GRANT SELECT, INSERT, UPDATE ON managed_stats.current_table_stats TO stats_writer;
                    GRANT SELECT, UPDATE (object_id) ON managed_stats.object_state TO stats_writer
                    """);
        }
        PostgresManagedStatisticsStore limited = asRole("SET ROLE stats_writer");
        Batch batch = limited.reserveBatch(writer);
        Measurement value = new Measurement(batch, COLLECTED, 20);
        assertThat(limited.publish(value)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(limited.confirmBatch(value)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(limited.objects().beginChange("cluster-1", ITEM)).isInstanceOf(Blocked.class);
        assertThatThrownBy(() -> limited.objects().cleanInvalidated(writer.version().objectId(), 1))
                .isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        assertThat(current()).contains(value);
        assertReleased();
    }

    @Test
    void testDamagedAssociation(@TempDir Path directory)
            throws Exception
    {
        ScopeKey good = key(directory, "W", "tenant-2", "version-1");
        Measurement zero = new Measurement(store.reserveBatch(good), COLLECTED, 0);
        Measurement bad = measurement(4);
        assertThat(store.publish(zero)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.publish(bad)).isEqualTo(PublishResult.PUBLISHED);
        try (Connection connection = open(); PreparedStatement corrupt = connection.prepareStatement(
                "UPDATE managed_stats.current_table_stats SET object_epoch = object_epoch + 1 WHERE scope_key = ?")) {
            corrupt.setBytes(1, writer.encoded());
            assertThat(corrupt.executeUpdate()).isOne();
        }
        assertThat(store.readPublished(List.of(writer, good))).containsOnlyKeys(good);
        assertThat(store.confirmBatch(bad)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(store.confirmBatch(zero)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.publish(measurement(6))).isEqualTo(PublishResult.UNKNOWN);
        assertThat(current()).contains(bad);
    }

    @Test
    void testReadOnlyRole()
            throws SQLException
    {
        Measurement value = measurement(18_000);
        store.publish(value);
        try (Connection connection = open();
                Statement statement = connection.createStatement()) {
            statement.execute(
                    """
                    CREATE ROLE stats_reader NOLOGIN;
                    GRANT USAGE ON SCHEMA managed_stats TO stats_reader;
                    GRANT SELECT ON managed_stats.current_table_stats, managed_stats.object_state TO stats_reader
                    """);
        }
        PostgresManagedStatisticsStore readOnly = asRole("SET ROLE stats_reader");
        assertThat(readOnly.confirmBatch(value)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(readOnly.readPublished(List.of(writer)).get(writer).measurement()).isEqualTo(value);
        assertThatThrownBy(() -> readOnly.reserveBatch(writer)).isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        assertThatThrownBy(() -> readOnly.publish(value)).isInstanceOf(SQLException.class).hasMessageContaining("permission denied");
        assertThat(current()).contains(value);
    }

    @Test
    void testConnectionAcquisitionUsesReadBudget()
            throws SQLException
    {
        try (Connection slow = open()) {
            PostgresManagedStatisticsStore delayed = new PostgresManagedStatisticsStore(timeout -> {
                assertThat(timeout).isBetween(1, 50);
                try (Statement statement = slow.createStatement()) {
                    // Consume the caller budget inside acquisition, before executing the actual read.
                    statement.execute("SELECT pg_sleep(0.1)");
                }
                return slow;
            });
            assertThatThrownBy(() -> delayed.readPublished(List.of(writer), java.time.Duration.ofMillis(50)))
                    .isInstanceOf(SQLTimeoutException.class);
            assertThat(slow.isClosed()).isTrue();
        }
    }

    @Test
    @Timeout(20)
    void testLockTimeouts()
            throws SQLException
    {
        Measurement first = measurement(0);
        Measurement second = measurement(18_000);
        store.publish(first);
        try (Connection blocker = open();
                Statement statement = blocker.createStatement()) {
            blocker.setAutoCommit(false);
            statement.execute("LOCK TABLE managed_stats.current_table_stats IN ACCESS EXCLUSIVE MODE");
            try {
                long start = nanoTime();
                assertThatThrownBy(() -> store.readPublished(List.of(writer)))
                        .isInstanceOfSatisfying(SQLException.class, failure -> assertThat(failure.getSQLState()).isIn("57014", "08006"));
                long failedRead = nanoTime();
                assertThatThrownBy(() -> store.publish(second))
                        .isInstanceOfSatisfying(SQLException.class, failure -> assertThat(failure.getSQLState()).isIn("57014", "08006"));
                long failedWrite = nanoTime();
                log.info("T03 locked read=%s ms write=%s ms", NANOSECONDS.toMillis(failedRead - start), NANOSECONDS.toMillis(failedWrite - failedRead));
                assertThat(failedRead - start).isLessThanOrEqualTo(SECONDS.toNanos(1));
                assertThat(failedWrite - failedRead).isLessThanOrEqualTo(SECONDS.toNanos(5));
            }
            finally {
                blocker.rollback();
            }
        }
        assertThat(store.readPublished(List.of(writer)).get(writer).measurement()).isEqualTo(first);
        assertThat(store.publish(second)).isEqualTo(PublishResult.PUBLISHED);
    }

    @ParameterizedTest
    @CsvSource({
            "source-2, cluster-1, item, load-1",
            "' ', cluster-1, item, load-1",
            "source-1, '\t', item, load-1",
            "source-1, cluster-1, ' ', load-1",
            "source-1, cluster-1, item, ' '",
    })
    void testUnverifiableControl(String source, String cluster, String table, String load, @TempDir Path directory)
            throws Exception
    {
        Authorized other = authorized(directory, "W", "tenant-1", "version-1", "mysql", "tpch", "other", "load-1", 1);
        ScopeKey good = other.key(store.objects().register(List.of(other.scope())));
        assertThat(good.version().objectId()).isNotEqualTo(writer.version().objectId());
        Measurement zero = new Measurement(store.reserveBatch(good), COLLECTED, 0);
        Measurement first = measurement(18_000);
        Measurement later = measurement(42);
        assertThat(store.publish(zero)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.publish(first)).isEqualTo(PublishResult.PUBLISHED);
        List<ScopeKey> keys = List.of(writer, good);
        Map<ScopeKey, Snapshot> before = store.readPublished(keys);
        assertThat(before).containsOnlyKeys(writer, good);
        assertThat(before.get(writer).measurement()).isEqualTo(first);
        assertThat(before.get(good).measurement()).isEqualTo(zero);
        assertThat(store.confirmBatch(first)).isEqualTo(PublishResult.PUBLISHED);
        long last = lastGeneration();

        // Break one registration after issuing both keys and both generations for the affected object.
        damageControl(source, cluster, table, load);
        assertThat(store.readPublished(keys)).containsOnlyKeys(good).containsEntry(good, before.get(good));
        assertThat(store.confirmBatch(zero)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(store.confirmBatch(first)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(store.publish(later)).isEqualTo(PublishResult.UNKNOWN);
        assertThatThrownBy(() -> store.reserveBatch(writer)).isInstanceOf(SQLException.class).hasMessageContaining("UNKNOWN");
        assertThat(lastGeneration()).isEqualTo(last);
        assertThat(current()).contains(first);
        assertReleased();
        log.info("R02 preserved zero for %s and original %s, generation still %s", good.version().objectId(), first.batch().id(), last);
    }

    private void damageControl(String source, String cluster, String table, String load)
            throws SQLException
    {
        try (Connection connection = open(); PreparedStatement update = connection.prepareStatement(
                """
                UPDATE managed_stats.object_state SET source_version = ?, cluster_id = ?, remote_table = ?, data_epoch = ?
                WHERE object_id = ?
                """)) {
            update.setString(1, source);
            update.setString(2, cluster);
            update.setString(3, table);
            update.setString(4, load);
            update.setObject(5, writer.version().objectId());
            assertThat(update.executeUpdate()).isOne();
        }
    }

    @Test
    void testReserveWithMalformedControl()
            throws SQLException
    {
        Measurement first = measurement(1);
        long last = lastGeneration();
        damageControl(" ", "cluster-1", "item", "load-1");
        assertThatThrownBy(() -> store.reserveBatch(writer)).isInstanceOf(SQLException.class).hasMessageContaining("UNKNOWN");
        assertThat(lastGeneration()).isEqualTo(last).isEqualTo(first.batch().generation());
        assertReleased();
    }

    @Test
    void testInsertWithMalformedControl()
            throws SQLException
    {
        Measurement value = measurement(10);
        damageControl(" ", "cluster-1", "item", "load-1");
        assertThat(store.publish(value)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(current()).isEmpty();
        assertThat(lastGeneration()).isEqualTo(value.batch().generation());
        assertReleased();
    }

    @Test
    void testLostReceiptWithMalformedControl()
            throws SQLException
    {
        Measurement value = measurement(10);
        PublishResult result = publishWithoutReceipt(value, connection -> {
            connection.commit();
            damageControl(" ", "cluster-1", "item", "load-1");
        });
        assertThat(result).isEqualTo(PublishResult.UNKNOWN);
        assertThat(store.confirmBatch(value)).isEqualTo(PublishResult.UNKNOWN);
        assertThat(current()).contains(value);
        assertThat(lastGeneration()).isEqualTo(value.batch().generation());
        assertReleased();
    }

    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void testLostFinalRegistrationReceipt(boolean committed)
            throws SQLException
    {
        Measurement first = measurement(20);
        assertThat(store.publish(first)).isEqualTo(PublishResult.PUBLISHED);
        Change change = beginChange();
        Map<UUID, List<Scope>> verified = Map.of(writer.version().objectId(), List.of(original.scope()));
        ManagedStatisticsObjectManager unreliable = new PostgresManagedStatisticsStore(_ -> interceptCommit(open(), connection -> {
            if (committed) {
                connection.commit();
            }
            else {
                connection.rollback();
            }
            throw new SQLException("Lost final registration acknowledgement");
        })).objects();
        assertThatThrownBy(() -> unreliable.completeChange(change, verified))
                .isInstanceOf(SQLException.class).hasMessage("Lost final registration acknowledgement");

        // The same client error has two durable outcomes. Observe it before any recovery.
        try (Connection observer = open(); PreparedStatement select = observer.prepareStatement(
                "SELECT state, object_epoch, operation_id FROM managed_stats.object_state WHERE object_id = ?")) {
            select.setObject(1, writer.version().objectId());
            try (ResultSet row = select.executeQuery()) {
                assertThat(row.next()).isTrue();
                assertThat(row.getString("state")).isEqualTo(committed ? "ACTIVE" : "INVALIDATING");
                assertThat(row.getLong("object_epoch")).isEqualTo(writer.version().objectEpoch() + 1);
                assertThat(row.getObject("operation_id", UUID.class)).isEqualTo(committed ? null : change.operationId());
                log.info("R02 final registration committed=%s state=%s epoch=%s operation=%s", committed, row.getString("state"), row.getLong("object_epoch"), row.getObject("operation_id"));
            }
        }
        assertThat(store.confirmBatch(first)).isEqualTo(PublishResult.INVALIDATED);
        assertThat(store.readPublished(List.of(writer))).isEmpty();
        ManagedStatisticsObjectManager recovery = store.objects();
        if (committed) {
            assertThat(recovery.pendingChanges("cluster-1")).isEmpty();
            assertThatThrownBy(() -> recovery.quarantine(change)).isInstanceOf(SQLException.class).hasMessageContaining("Stale");
        }
        else {
            assertThat(recovery.pendingChanges("cluster-1")).containsExactly(new Pending(change, false));
            assertThat(recovery.resolve(original.scope())).isEmpty();
            recovery.quarantine(change);
            assertThat(recovery.pendingChanges("cluster-1")).containsExactly(new Pending(change, true));
            assertThatThrownBy(() -> complete(change)).isInstanceOf(SQLException.class).hasMessageContaining("Stale");
            recovery.reconcile(change, verified);
        }
        assertThat(recovery.resolve(original.scope())).contains(change.objects().getFirst());
        assertThat(recovery.pendingChanges("cluster-1")).isEmpty();
        assertThatThrownBy(() -> complete(change)).isInstanceOf(SQLException.class).hasMessageContaining("Stale");
        assertThat(recovery.resolve(original.scope())).contains(change.objects().getFirst());
        assertThat(current()).contains(first);
        assertReleased();
    }

    @Test
    void testMalformedControlBlocksChange()
            throws SQLException
    {
        damageControl(" ", "cluster-1", "item", "load-1");
        assertThat(store.objects().beginChange("cluster-1", ITEM)).isInstanceOfSatisfying(Blocked.class, blocked ->
                assertThat(blocked.cause().getMessage()).contains("Invalid statistics object"));
        assertThat(store.objects().pendingChanges("cluster-1")).isEmpty();
        assertReleased();
    }

    @Test
    void testMalformedPendingControl()
            throws SQLException
    {
        Change change = beginChange();
        damageControl(" ", "cluster-1", "item", "load-1");
        assertThatThrownBy(() -> store.objects().pendingChanges("cluster-1")).isInstanceOf(SQLException.class).hasMessageContaining("Invalid statistics object");
        assertThatThrownBy(() -> complete(change)).isInstanceOf(SQLException.class).hasMessageContaining("Invalid statistics object");
        // Restore only the fixture field and check the original operation was neither completed nor replaced.
        damageControl("source-1", "cluster-1", "item", "load-1");
        assertThat(store.objects().pendingChanges("cluster-1")).containsExactly(new Pending(change, false));
        assertReleased();
    }

    private Measurement measurement(long rows)
            throws SQLException
    {
        return new Measurement(store.reserveBatch(writer), COLLECTED, rows);
    }

    // Observe the committed row through independent JDBC, even when the store's own reader is under test.
    private Optional<Measurement> current()
            throws SQLException
    {
        try (Connection connection = open();
                PreparedStatement select = connection.prepareStatement(
                        """
                        SELECT generation, batch_id, collected_at, row_count
                        FROM managed_stats.current_table_stats WHERE scope_key = ?
                        """)) {
            select.setBytes(1, writer.encoded());
            try (ResultSet result = select.executeQuery()) {
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(new Measurement(
                        new Batch(writer, result.getLong("generation"), result.getString("batch_id")),
                        result.getObject("collected_at", OffsetDateTime.class).toInstant(),
                        result.getLong("row_count")));
            }
        }
    }

    @FunctionalInterface
    private interface Commit
    {
        void run(Connection connection)
                throws SQLException;
    }

    // Only intercept the commit boundary. All statements and transaction effects use the real server.
    private static Connection interceptCommit(Connection connection, Commit commit)
    {
        return (Connection) Proxy.newProxyInstance(Connection.class.getClassLoader(), new Class<?>[] {Connection.class}, (_, method, args) -> {
            if (method.getName().equals("commit")) {
                commit.run(connection);
                return null;
            }
            try {
                return method.invoke(connection, args);
            }
            catch (InvocationTargetException e) {
                throw e.getCause();
            }
        });
    }

    private Connection asReadOnlyConnection()
            throws SQLException
    {
        Connection connection = open();
        try (Statement statement = connection.createStatement()) {
            statement.execute("SET default_transaction_read_only = on");
            return connection;
        }
        catch (SQLException failure) {
            connection.close();
            throw failure;
        }
    }

    private Connection open()
            throws SQLException
    {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    // Derive real M03 keys through the authorization path. Never construct a key from a table name alone.
    private ScopeKey key(Path directory, String user, String tenant, String version)
            throws IOException, SQLException
    {
        Authorized authorized = authorized(directory, user, tenant, version, "mysql", "tpch", "item", "load-1", 1);
        return authorized.key(store.objects().resolve(authorized.scope()).orElseThrow());
    }

    record Authorized(ManagedStatisticsScope mapping, Scope scope)
    {
        ScopeKey key(ObjectVersion version)
        {
            return (ScopeKey) mapping.keyFor(scope, version);
        }
    }

    static Authorized authorized(Path directory, String user, String tenant, String version, String catalog, String schema, String table, String load, long instance)
            throws IOException
    {
        String catalogId = catalog + ":normal:v1";
        Source source = new Source("source-" + instance, new UUID(0, instance), "mysql-reader@%", "NONE");
        Path file = Files.writeString(directory.resolve("scope.json"),
                """
                {"clusterId":"cluster-1","mappingVersion":"%s","entries":[{
                  "subject":{"user":"%s","catalogId":"%s","schema":"%s","table":"%s"},
                  "remoteCatalog":"%s","remoteSchema":null,"remoteTable":"%s",
                  "tenantId":"%s","rowPolicyVersion":"rows-1","columnMaskVersion":"masks-1",
                  "identityMode":"FIXED","source":{"version":"%s","instanceId":"%s","account":"mysql-reader@%%","roles":"NONE"},"accessScopeId":"full","maintenance":%s,
                  "validFrom":"2026-12-13T00:00:00Z","validUntil":"2026-12-13T01:00:00Z","dataEpoch":"%s"}]}
                """.formatted(version, user, catalogId, schema, table, schema, table, tenant, source.version(), source.instanceId(), user.equals("W"), load));
        ManagedStatisticsScope mapping = ManagedStatisticsScope.load(
                new ManagedStatisticsConfig().setEnabled(true).setClusterId("cluster-1").setScopeFile(file.toFile()), Clock.fixed(COLLECTED, UTC));
        ManagedStatisticsTarget target = new ManagedStatisticsTarget(
                new SchemaTableName(schema, table),
                Optional.of(schema),
                Optional.empty(),
                table,
                List.of(new ColumnBinding("i_item_sk", BIGINT, Optional.empty()), new ColumnBinding("i_manager_id", BIGINT, Optional.empty())));
        Session session = testSessionBuilder()
                .setTransactionId(TransactionId.create())
                .setIdentity(Identity.ofUser(user))
                .setOriginalIdentity(Identity.ofUser(user))
                .setDirectAuthentication(verifiedAuthentication(user))
                .setQueryId(new QueryId("test_store"))
                .setStart(COLLECTED)
                .build();
        Scope scope = (Scope) mapping.resolve(
                new AllowAllAccessControl(),
                session,
                CatalogHandle.fromId(catalogId),
                Optional.of(new ManagedStatisticsBinding(target, source, new ConnectorTableHandle() {})),
                user.equals("W") ? MAINTAIN : READ);
        return new Authorized(mapping, scope);
    }
}

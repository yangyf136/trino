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
import io.trino.connector.CatalogHandle;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;
import io.trino.managedstats.PostgresManagedStatisticsStore.Batch;
import io.trino.managedstats.PostgresManagedStatisticsStore.Measurement;
import io.trino.managedstats.PostgresManagedStatisticsStore.PublishResult;
import io.trino.security.AllowAllAccessControl;
import io.trino.security.SecurityContext;
import io.trino.spi.QueryId;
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
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Execution;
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
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;

import static io.trino.managedstats.ManagedStatisticsScope.Operation.MAINTAIN;
import static io.trino.managedstats.ManagedStatisticsScope.Operation.READ;
import static io.trino.spi.type.BigintType.BIGINT;
import static io.trino.testing.assertions.Assert.assertEventually;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.ZoneOffset.UTC;
import static java.util.concurrent.Executors.newSingleThreadExecutor;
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
        }
        writer = key(directory, "W", "tenant-1", "version-1");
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
            statement.execute("TRUNCATE managed_stats.current_table_stats");
        }
    }

    @Test
    void testSchema()
            throws SQLException
    {
        try (Connection connection = open();
                Statement statement = connection.createStatement();
                ResultSet tables = statement.executeQuery("SELECT table_name FROM information_schema.tables WHERE table_schema = 'managed_stats'")) {
            assertThat(tables.next()).isTrue();
            assertThat(tables.getString(1)).isEqualTo("current_table_stats");
            assertThat(tables.next()).isFalse();
        }

        try (Connection connection = open();
                PreparedStatement insert = connection.prepareStatement(
                        """
                        INSERT INTO managed_stats.current_table_stats (scope_key, generation, batch_id, collected_at, row_count)
                        VALUES (?, nextval('managed_stats.collection_generation'), 'manual', ?, ?)
                        RETURNING scope_key, generation, collected_at, published_at, row_count
                        """)) {
            insert.setBytes(1, writer.encoded());
            insert.setObject(2, COLLECTED.atOffset(UTC));
            insert.setLong(3, 0);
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
                        INSERT INTO managed_stats.current_table_stats (scope_key, generation, batch_id, collected_at, row_count)
                        VALUES (?, ?, ?, ?, ?)
                        """)) {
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
                new Measurement(new Batch(writer, batch.generation(), batch.generation() + ":other"), COLLECTED, 18_000))) {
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
        Measurement first = measurement(1);
        Measurement second = measurement(2);
        Measurement third = measurement(3);
        assertThat(publishWithoutReceipt(first, Connection::commit)).isEqualTo(PublishResult.PUBLISHED);
        assertThat(current()).contains(first);
        // A prior version does not prove whether the in-flight commit will still become visible.
        assertThat(publishWithoutReceipt(second, connection -> {
            assertThat(current()).contains(first);
            connection.rollback();
        })).isEqualTo(PublishResult.UNKNOWN);
        assertThat(current()).contains(first);
        assertThat(publishWithoutReceipt(second, connection -> {
            connection.commit();
            assertThat(store.publish(third)).isEqualTo(PublishResult.PUBLISHED);
        })).isEqualTo(PublishResult.SUPERSEDED);
        assertThat(current()).contains(third);
    }

    private PublishResult publishWithoutReceipt(Measurement value, Commit action)
            throws SQLException
    {
        AtomicInteger opens = new AtomicInteger();
        try (Connection original = open()) {
            PostgresManagedStatisticsStore unreliable = new PostgresManagedStatisticsStore(_ -> {
                if (opens.incrementAndGet() == 1) {
                    return interceptCommit(original, connection -> {
                        action.run(connection);
                        throw new SQLException("Lost commit acknowledgement");
                    });
                }
                assertThat(original.isClosed()).isTrue();
                return open();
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

    private Connection open()
            throws SQLException
    {
        return DriverManager.getConnection(postgres.getJdbcUrl(), postgres.getUsername(), postgres.getPassword());
    }

    // Derive real M03 keys through the authorization path. Never construct a key from a table name alone.
    private static ScopeKey key(Path directory, String user, String tenant, String version)
            throws IOException
    {
        Path file = Files.writeString(directory.resolve("scope.json"),
                """
                {"clusterId":"cluster-1","mappingVersion":"%s","entries":[{
                  "subject":{"user":"%s","catalogId":"mysql:normal:v1","schema":"tpch","table":"item"},
                  "remoteCatalog":"tpch","remoteSchema":null,"remoteTable":"item",
                  "tenantId":"%s","rowPolicyVersion":"rows-1","columnMaskVersion":"masks-1",
                  "proxyScope":"mysql-reader","accessScopeId":"full","maintenance":%s,
                  "validFrom":"2026-12-13T00:00:00Z","validUntil":"2026-12-13T01:00:00Z","dataEpoch":"load-1"}]}
                """.formatted(version, user, tenant, user.equals("W")));
        ManagedStatisticsScope mapping = ManagedStatisticsScope.load(
                new ManagedStatisticsConfig().setEnabled(true).setClusterId("cluster-1").setScopeFile(file.toFile()), Clock.fixed(COLLECTED, UTC));
        ManagedStatisticsTarget target = new ManagedStatisticsTarget(
                new SchemaTableName("tpch", "item"),
                Optional.of("tpch"),
                Optional.empty(),
                "item",
                List.of(new ColumnBinding("i_item_sk", BIGINT, Optional.empty())));
        SecurityContext context = new SecurityContext(TransactionId.create(), Identity.ofUser(user), new QueryId("test_store"), COLLECTED);
        Scope scope = (Scope) mapping.resolve(
                new AllowAllAccessControl(),
                context,
                CatalogHandle.fromId("mysql:normal:v1"),
                target,
                Optional.of("mysql-reader"),
                user.equals("W") ? MAINTAIN : READ);
        return (ScopeKey) mapping.keyFor(target, scope);
    }
}

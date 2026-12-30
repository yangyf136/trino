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
import io.trino.managedstats.ManagedStatisticsObjectManager.Blocked;
import io.trino.managedstats.ManagedStatisticsObjectManager.Change;
import io.trino.managedstats.ManagedStatisticsObjectManager.Pending;
import io.trino.managedstats.ManagedStatisticsObjectManager.Target;
import io.trino.managedstats.ManagedStatisticsScope.ObjectVersion;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.trino.managedstats.TestPostgresManagedStatisticsStore.authorized;
import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TestManagedStatisticsRecovery
{
    private static final Logger log = Logger.get(TestManagedStatisticsRecovery.class);

    @Test
    void testMigrationAndRollback(@TempDir Path directory)
            throws Exception
    {
        String migration = Resources.toString(Resources.getResource("managedstats/002-object-lifecycle.sql"), UTF_8);
        try (PostgreSQLContainer database = new PostgreSQLContainer("postgres:18")) {
            database.start();
            try (Connection owner = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
                    Statement ddl = owner.createStatement()) {
                ddl.execute(Resources.toString(Resources.getResource("managedstats/001-row-count.sql"), UTF_8));
                String legacy =
                        """
                        INSERT INTO managed_stats.current_table_stats(scope_key, generation, batch_id, collected_at, row_count)
                        VALUES (decode('0101', 'hex'), nextval('managed_stats.collection_generation'), 'legacy', now(), 18000)
                        """;
                ddl.execute(legacy);
                // A controlled P1-01 vector is only a test input. Without 002 it must never authorize a reservation.
                var sample = authorized(directory, "W", "tenant-1", "version-1", "mysql", "tpch", "item", "load-1", 1);
                var key = sample.key(new ObjectVersion(sample.scope().object(), new UUID(0, 2), 1));
                assertThat(key.encoded()).hasSize(282);
                PostgresManagedStatisticsStore store = new PostgresManagedStatisticsStore(database.getJdbcUrl(), database.getUsername(), database.getPassword());
                assertThatThrownBy(() -> store.reserveBatch(key)).isInstanceOf(SQLException.class).hasMessageContaining("object_state");
                // Exercise the deployment transaction on a populated 001, then abandon it before commit.
                ddl.execute(migration.replace("COMMIT;", "ROLLBACK;"));
                assertThat(number(ddl, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'managed_stats'")).isOne();
                assertThat(number(ddl, "SELECT row_count FROM managed_stats.current_table_stats")).isEqualTo(18_000);
                ddl.execute(migration);
                assertThat(store.readPublished(List.of(key))).isEmpty();
                assertThatThrownBy(() -> store.reserveBatch(key)).isInstanceOf(SQLException.class).hasMessageContaining("UNKNOWN");
                assertThat(number(ddl, "SELECT count(*) FROM managed_stats.object_state")).isZero();
                assertThat(number(ddl, "SELECT count(*) FROM managed_stats.current_table_stats WHERE object_id IS NULL AND object_epoch IS NULL")).isOne();
                assertThatThrownBy(() -> ddl.execute(legacy.replace("0101", "0102"))).isInstanceOf(SQLException.class).hasMessageContaining("registered_version");
                assertThat(number(ddl, "SELECT nextval('managed_stats.collection_generation')")).isEqualTo(3);
                assertThat(number(ddl, "SELECT count(*) FROM pg_sequences WHERE schemaname = 'managed_stats' AND NOT cycle")).isOne();
                // Operational rollback: keep the new state fenced, never expose old keys to a legacy reader.
                ddl.execute("ALTER SCHEMA managed_stats RENAME TO isolated_stats");
                assertThatThrownBy(() -> ddl.execute(legacy)).isInstanceOf(SQLException.class).hasMessageContaining("does not exist");
                assertThat(number(ddl, "SELECT row_count FROM isolated_stats.current_table_stats")).isEqualTo(18_000);
                ddl.execute("ALTER SCHEMA isolated_stats RENAME TO managed_stats");
                log.info("001 rollback preserved 18000, 002 fenced one legacy row, noncycling sequence advanced to 3");
            }
        }
    }

    private static long number(Statement statement, String sql)
            throws SQLException
    {
        try (ResultSet result = statement.executeQuery(sql)) {
            assertThat(result.next()).isTrue();
            return result.getLong(1);
        }
    }

    @Test
    void testAffectedAliasesAndStableOrder(@TempDir Path directory)
            throws Exception
    {
        try (PostgreSQLContainer database = new PostgreSQLContainer("postgres:18")) {
            ManagedStatisticsObjectManager manager = deploy(database);
            Scope item = scope(directory, "mysql", "tpch", "item");
            Scope alias = scope(directory, "alias", "tpch", "item");
            Scope target = scope(directory, "mysql", "tpch", "target");
            Scope other = scope(directory, "mysql", "other", "item");
            ObjectVersion first = manager.register(List.of(item, alias));
            ObjectVersion second = manager.register(List.of(target));
            ObjectVersion third = manager.register(List.of(other));
            assertThat(manager.resolve(alias)).contains(first);
            assertThatThrownBy(() -> manager.register(List.of(alias))).isInstanceOf(SQLException.class);

            Target sourceName = new Target("alias", Optional.of("tpch"), Optional.of("item"));
            Target destination = new Target("mysql", Optional.of("tpch"), Optional.of("target"));
            Change rename = (Change) manager.beginChange("cluster-1", List.of(destination, sourceName));
            assertThat(rename.objects()).extracting(value -> value.objectId().toString()).isSorted();
            assertThat(rename.objects()).extracting(ObjectVersion::objectId).containsExactlyInAnyOrder(first.objectId(), second.objectId());
            assertThat(manager.resolve(other)).contains(third);
            assertThat(manager.resolve(item)).isEmpty();
            assertThat(manager.resolve(alias)).isEmpty();
            assertThat(manager.beginChange("cluster-1", List.of(sourceName))).isInstanceOf(Blocked.class);
            assertThatThrownBy(() -> manager.register(List.of(scope(directory, "mysql", "tpch", "new_name")))).isInstanceOf(SQLException.class);
            assertThatThrownBy(() -> manager.completeChange(rename, Map.of(first.objectId(), List.of()))).isInstanceOf(SQLException.class);
            // A known source failure requires fresh verification of every alias, even if names did not change.
            assertThatThrownBy(() -> manager.completeChange(rename, Map.of(first.objectId(), List.of(item), second.objectId(), List.of(target))))
                    .isInstanceOf(SQLException.class);
            assertThat(manager.resolve(target)).isEmpty();
            manager.completeChange(rename, Map.of(first.objectId(), List.of(item, alias), second.objectId(), List.of(target)));
            assertThat(manager.resolve(alias).orElseThrow().objectEpoch()).isEqualTo(first.objectEpoch() + 1);

            Change schema = (Change) manager.beginChange("cluster-1", List.of(new Target("mysql", Optional.of("tpch"), Optional.empty())));
            assertThat(schema.objects()).hasSize(2);
            assertThat(manager.resolve(other)).contains(third);
            manager.completeChange(schema, Map.of(first.objectId(), List.of(), second.objectId(), List.of()));
            assertThat(manager.resolve(alias)).isEmpty();
            ObjectVersion recreated = manager.register(List.of(item));
            assertThat(recreated.objectId()).isEqualTo(first.objectId());
            assertThat(recreated.objectEpoch()).isGreaterThan(first.objectEpoch() + 2);
            Change catalog = (Change) manager.beginChange("cluster-1", List.of(new Target("mysql", Optional.empty(), Optional.empty())));
            assertThat(catalog.objects()).extracting(ObjectVersion::objectId).containsExactlyInAnyOrder(first.objectId(), third.objectId());
            assertThat(manager.resolve(other)).isEmpty();
            log.info("T18/T19 rename=%s schema=%s catalog=%s", rename, schema, catalog);
        }
    }

    @Test
    void testRecoveryAfterRestart(@TempDir Path directory)
            throws Exception
    {
        try (PostgreSQLContainer database = new PostgreSQLContainer("postgres:18")) {
            ManagedStatisticsObjectManager manager = deploy(database);
            Scope item = scope(directory, "mysql", "tpch", "item");
            ObjectVersion original = manager.register(List.of(item));
            List<Target> targets = List.of(new Target("mysql", Optional.of("tpch"), Optional.of("item")));
            Change first = (Change) manager.beginChange("cluster-1", targets);
            Map<UUID, List<Scope>> verified = Map.of(original.objectId(), List.of(item));
            // Simulate the coordinator losing all local state, including the operation token.
            ManagedStatisticsObjectManager restarted = manager(database);
            assertThat(restarted.resolve(item)).isEmpty();
            assertThat(restarted.pendingChanges("cluster-1")).containsExactly(new Pending(first, false));
            assertThatThrownBy(() -> restarted.reconcile(first, verified)).isInstanceOf(SQLException.class);
            restarted.quarantine(first);
            assertThat(manager(database).pendingChanges("cluster-1")).containsExactly(new Pending(first, true));
            assertThatThrownBy(() -> manager.completeChange(first, verified)).isInstanceOf(SQLException.class);
            assertThat(restarted.resolve(item)).isEmpty();
            restarted.reconcile(first, verified);
            Change next = (Change) restarted.beginChange("cluster-1", targets);
            assertThatThrownBy(() -> manager.completeChange(first, verified)).isInstanceOf(SQLException.class);
            assertThat(restarted.pendingChanges("cluster-1")).containsExactly(new Pending(next, false));
            restarted.completeChange(next, verified);
            assertThat(restarted.resolve(item).orElseThrow().objectEpoch()).isEqualTo(original.objectEpoch() + 2);
            assertThat(restarted.pendingChanges("cluster-1")).isEmpty();
            log.info("T28 recovered=%s next=%s", first, next);
        }
    }

    private static Scope scope(Path directory, String catalog, String schema, String table)
            throws IOException
    {
        return authorized(directory, "W", "tenant-1", "version-1", catalog, schema, table, "load-1", 1).scope();
    }

    private static ManagedStatisticsObjectManager deploy(PostgreSQLContainer database)
            throws Exception
    {
        database.start();
        try (Connection owner = DriverManager.getConnection(database.getJdbcUrl(), database.getUsername(), database.getPassword());
                Statement ddl = owner.createStatement()) {
            ddl.execute(Resources.toString(Resources.getResource("managedstats/001-row-count.sql"), UTF_8));
            ddl.execute(Resources.toString(Resources.getResource("managedstats/002-object-lifecycle.sql"), UTF_8));
        }
        return manager(database);
    }

    private static ManagedStatisticsObjectManager manager(PostgreSQLContainer database)
    {
        return new PostgresManagedStatisticsStore(database.getJdbcUrl(), database.getUsername(), database.getPassword()).objects();
    }
}

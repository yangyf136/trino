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
import org.junit.jupiter.api.Test;
import org.testcontainers.postgresql.PostgreSQLContainer;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TestManagedStatisticsRecovery
{
    private static final Logger log = Logger.get(TestManagedStatisticsRecovery.class);

    @Test
    void testMigrationAndRollback()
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
                // Exercise the deployment transaction on a populated 001, then abandon it before commit.
                ddl.execute(migration.replace("COMMIT;", "ROLLBACK;"));
                assertThat(number(ddl, "SELECT count(*) FROM information_schema.tables WHERE table_schema = 'managed_stats'")).isOne();
                assertThat(number(ddl, "SELECT row_count FROM managed_stats.current_table_stats")).isEqualTo(18_000);
                ddl.execute(migration);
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
}

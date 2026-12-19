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
import io.trino.connector.CatalogHandle;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;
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

import static io.trino.managedstats.ManagedStatisticsScope.Operation.MAINTAIN;
import static io.trino.managedstats.ManagedStatisticsScope.Operation.READ;
import static io.trino.spi.type.BigintType.BIGINT;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.time.ZoneOffset.UTC;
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

    @BeforeAll
    void setUp(@TempDir Path directory)
            throws Exception
    {
        postgres.start();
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

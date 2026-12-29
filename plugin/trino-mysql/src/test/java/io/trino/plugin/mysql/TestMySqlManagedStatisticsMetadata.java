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
package io.trino.plugin.mysql;

import io.airlift.units.Duration;
import io.trino.Session;
import io.trino.managedstats.ManagedStatisticsConfig;
import io.trino.managedstats.ManagedStatisticsScope;
import io.trino.managedstats.ManagedStatisticsScope.Denial;
import io.trino.managedstats.ManagedStatisticsScope.KeyResult;
import io.trino.managedstats.ManagedStatisticsScope.Operation;
import io.trino.managedstats.ManagedStatisticsScope.Resolution;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;
import io.trino.metadata.QualifiedObjectName;
import io.trino.metadata.TableHandle;
import io.trino.plugin.base.cache.identity.SingletonIdentityCacheMapping;
import io.trino.plugin.base.mapping.DefaultIdentifierMapping;
import io.trino.plugin.base.security.FileBasedSystemAccessControl;
import io.trino.plugin.jdbc.BaseJdbcConfig;
import io.trino.plugin.jdbc.CachingJdbcClient;
import io.trino.plugin.jdbc.DefaultJdbcMetadata;
import io.trino.plugin.jdbc.DefaultQueryBuilder;
import io.trino.plugin.jdbc.JdbcColumnHandle;
import io.trino.plugin.jdbc.JdbcProcedureHandle;
import io.trino.plugin.jdbc.JdbcProcedureHandle.ProcedureQuery;
import io.trino.plugin.jdbc.JdbcQueryRelationHandle;
import io.trino.plugin.jdbc.JdbcRelationHandle;
import io.trino.plugin.jdbc.JdbcStatisticsConfig;
import io.trino.plugin.jdbc.JdbcTableHandle;
import io.trino.plugin.jdbc.PreparedQuery;
import io.trino.plugin.jdbc.RemoteTableName;
import io.trino.plugin.jdbc.TypeHandlingJdbcConfig;
import io.trino.plugin.jdbc.TypeHandlingJdbcSessionProperties;
import io.trino.plugin.jdbc.logging.RemoteQueryModifier;
import io.trino.security.SecurityContext;
import io.trino.spi.connector.ConnectorSession;
import io.trino.spi.connector.ConnectorTableHandle;
import io.trino.spi.connector.ManagedStatisticsTarget;
import io.trino.spi.connector.ManagedStatisticsTarget.ColumnBinding;
import io.trino.spi.connector.SchemaTableName;
import io.trino.spi.predicate.TupleDomain;
import io.trino.spi.security.Identity;
import io.trino.testing.QueryRunner;
import io.trino.testing.TestingConnectorSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;
import java.util.stream.Stream;

import static io.trino.managedstats.ManagedStatisticsScope.Operation.MAINTAIN;
import static io.trino.managedstats.ManagedStatisticsScope.Operation.READ;
import static io.trino.spi.type.DoubleType.DOUBLE;
import static io.trino.spi.type.IntegerType.INTEGER;
import static io.trino.testing.TestingConnectorSession.SESSION;
import static io.trino.type.InternalTypeManager.TESTING_TYPE_MANAGER;
import static java.time.ZoneOffset.UTC;
import static java.util.concurrent.TimeUnit.MINUTES;
import static java.util.stream.Collectors.joining;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;

@TestInstance(PER_CLASS)
public class TestMySqlManagedStatisticsMetadata
{
    private static final SchemaTableName TABLE = new SchemaTableName("tpch", "item");
    private static final JdbcTableHandle BASE = table("item");

    private TestingMySqlServer server;
    private MySqlClient client;
    private MySqlMetadata metadata;

    @BeforeAll
    void setUp()
    {
        server = new TestingMySqlServer();
        server.execute("CREATE TABLE tpch.item (i_item_sk BIGINT, i_manager_id BIGINT)");
        server.execute("CREATE TABLE tpch.other LIKE tpch.item");
        server.execute("CREATE VIEW tpch.item_view AS SELECT * FROM tpch.item");
        server.execute("CREATE TABLE tpch.partitioned_item (id INT) PARTITION BY HASH(id) PARTITIONS 2");
        client = new MySqlClient(
                new BaseJdbcConfig(),
                new JdbcStatisticsConfig(),
                _ -> server.createConnection(),
                new DefaultQueryBuilder(RemoteQueryModifier.NONE),
                TESTING_TYPE_MANAGER,
                new DefaultIdentifierMapping(),
                RemoteQueryModifier.NONE);
        metadata = new MySqlMetadata(client, client, Set.of());
    }

    @AfterAll
    void tearDown()
    {
        server.close();
    }

    @Test
    void testBaseRelationIdentity()
    {
        assertThat(new DefaultJdbcMetadata(client, true, Set.of()).getManagedStatisticsTarget(SESSION, BASE)).isEmpty();
        assertThat(new DefaultJdbcMetadata(client, true, Set.of()).getManagedStatisticsBinding(SESSION, BASE)).isEmpty();
        JdbcTableHandle other = table("other");
        // Native JDBC equality intentionally ignores the remote name.
        assertThat(other).isEqualTo(BASE);
        ManagedStatisticsTarget target = target(BASE).orElseThrow();
        assertThat(target.table()).isEqualTo(TABLE);
        assertThat(target.remoteCatalog()).contains("tpch");
        assertThat(target.remoteSchema()).isEmpty();
        assertThat(target.remoteTable()).isEqualTo("item");
        assertThat(target(other).orElseThrow().remoteTable()).isEqualTo("other");
        assertThat(target(table("item_view"))).isEmpty();
        assertThat(target(table("partitioned_item"))).isEmpty();
        assertThat(target(table("absent"))).isEmpty();
    }

    @Test
    void testOriginalSchema()
    {
        server.execute("CREATE TABLE tpch.changed (i_item_sk INT, i_manager_id BIGINT)");
        CachingJdbcClient cached = new CachingJdbcClient(client, Set.of(), new SingletonIdentityCacheMapping(), new BaseJdbcConfig().setMetadataCacheTtl(new Duration(1, MINUTES)));
        cached.getColumns(SESSION, TABLE, BASE.asPlainTable().getRemoteTableName());
        MySqlMetadata metadata = new MySqlMetadata(cached, client, Set.of());
        ManagedStatisticsTarget changed = metadata.getManagedStatisticsTarget(SESSION, table("changed")).orElseThrow();
        assertThat(changed.columns().getFirst().type()).isEqualTo(INTEGER);
    }

    @Test
    void testUnsupportedColumn()
    {
        server.execute("CREATE TABLE tpch.incomplete (id BIGINT, flags BIT(10))");
        ConnectorSession session = TestingConnectorSession.builder()
                .setPropertyMetadata(new TypeHandlingJdbcSessionProperties(new TypeHandlingJdbcConfig()).getSessionProperties())
                .build();
        JdbcTableHandle incomplete = table("incomplete");
        assertThat(client.getColumns(session, TABLE, incomplete.asPlainTable().getRemoteTableName())).extracting(JdbcColumnHandle::getColumnName).containsExactly("id");
        assertThat(metadata.getManagedStatisticsTarget(session, incomplete)).isEmpty();
    }

    @Test
    void testRejectSyntheticRelation()
    {
        JdbcRelationHandle named = BASE.getRelationHandle();
        JdbcRelationHandle query = new JdbcQueryRelationHandle(new PreparedQuery("SELECT id + 1 FROM item", List.of()));
        Optional<Set<SchemaTableName>> noReferences = Optional.of(Set.of());
        assertThat(target(new JdbcProcedureHandle(new ProcedureQuery("call p()"), List.of()))).isEmpty();
        assertThat(target(BASE.intersectedWithConstraint(TupleDomain.none()))).isEmpty();
        assertThat(target(handle(query, OptionalLong.empty(), noReferences, Optional.empty()))).isEmpty();
        assertThat(target(handle(named, OptionalLong.of(1), noReferences, Optional.empty()))).isEmpty();
        assertThat(target(handle(named, OptionalLong.empty(), Optional.empty(), Optional.empty()))).isEmpty();
        assertThat(target(handle(named, OptionalLong.empty(), Optional.of(Set.of(TABLE)), Optional.empty()))).isEmpty();
        assertThat(target(handle(named, OptionalLong.empty(), noReferences, Optional.of("proxy")))).isEmpty();
        assertThat(target(handle(
                new JdbcQueryRelationHandle(new PreparedQuery("SELECT * FROM item JOIN other USING (i_item_sk)", List.of())),
                OptionalLong.empty(),
                Optional.of(Set.of(new SchemaTableName("tpch", "other"))),
                Optional.empty()))).isEmpty();
    }

    @Test
    void testProjectionBinding()
    {
        List<JdbcColumnHandle> columns = client.getColumns(SESSION, TABLE, BASE.asPlainTable().getRemoteTableName());
        JdbcColumnHandle manager = columns.getLast();
        List<ColumnBinding> bindings = target(project(List.of(manager))).orElseThrow().columns();
        assertThat(bindings).extracting(ColumnBinding::name).containsExactly("i_item_sk", "i_manager_id");
        assertThat(bindings.getFirst().handle()).isEmpty();
        assertThat(bindings.getLast().handle().orElseThrow()).isSameAs(manager);
        assertThat(target(project(List.of(manager, manager)))).isEmpty();
        assertThat(target(project(List.of(new JdbcColumnHandle("computed", manager.getJdbcTypeHandle(), manager.getColumnType()))))).isEmpty();
        assertThat(target(project(List.of(new JdbcColumnHandle(manager.getColumnName(), manager.getJdbcTypeHandle(), DOUBLE))))).isEmpty();
    }

    @Test
    void testControlledIdentities(@TempDir Path directory)
            throws Exception
    {
        Path rules = Files.writeString(directory.resolve("access.json"),
                """
                {"tables":[
                  {"user":"W","privileges":["SELECT","INSERT"]},
                  {"user":"R","privileges":["SELECT"]},
                  {"user":"X","privileges":["SELECT"],"filter":"i_item_sk > 1"}
                ]}
                """);
        try (QueryRunner runner = MySqlQueryRunner.builder(server)
                .setWorkerCount(1)
                .setSystemAccessControl(FileBasedSystemAccessControl.NAME, Map.of("security.config-file", rules.toString()))
                .build()) {
            Session writer = session(runner, "W");
            Session reader = session(runner, "R");
            Session filtered = session(runner, "X");
            server.execute("CREATE TABLE tpch.scope_item LIKE tpch.item");
            runner.execute(writer, "INSERT INTO scope_item VALUES (1, 10), (2, 20)");
            assertThatThrownBy(() -> runner.execute(reader, "INSERT INTO scope_item VALUES (3, 30)"))
                    .hasMessageContaining("Cannot insert into table mysql.tpch.scope_item");
            assertThat(runner.execute(writer, "SELECT count(*) FROM scope_item").getOnlyValue()).isEqualTo(2L);
            assertThat(runner.execute(reader, "SELECT count(*) FROM scope_item").getOnlyValue()).isEqualTo(2L);
            assertThat(runner.execute(filtered, "SELECT count(*) FROM scope_item").getOnlyValue()).isEqualTo(1L);

            // The three Trino users share a fixed MySQL account in this isolated catalog.
            // Verify it directly before using it as proxy evidence, independently of the file.
            String proxy;
            try (Connection connection = server.createConnection();
                    Statement statement = connection.createStatement();
                    ResultSet result = statement.executeQuery("SELECT CURRENT_USER()")) {
                assertThat(result.next()).isTrue();
                proxy = result.getString(1);
                assertThat(proxy).isEqualTo(server.getUsername() + "@%");
            }
            String catalogId = runner.inTransaction(writer, session -> runner.getPlannerContext().getMetadata().getCatalogHandle(session, "mysql").orElseThrow().getId());
            String rows = Stream.of("W", "R", "X")
                    .map(user -> """
                                 {"subject":{"user":"%s","catalogId":"%s","schema":"tpch","table":"scope_item"},
                                  "remoteCatalog":"tpch","remoteSchema":null,"remoteTable":"scope_item",
                                  "tenantId":"test","rowPolicyVersion":"1","columnMaskVersion":"1",
                                  "proxyScope":"%s","accessScopeId":"full","maintenance":%s,
                                  "validFrom":"2026-12-13T00:00:00Z","validUntil":"2026-12-13T01:00:00Z","dataEpoch":"load-1"}
                                 """.formatted(user, catalogId, server.getUsername() + "@%", user.equals("W")))
                    .collect(joining(","));
            String json =
                    """
                    {"clusterId":"test","mappingVersion":"1","entries":[%s]}
                    """.formatted(rows);
            Path file = Files.writeString(directory.resolve("scope.json"), json);
            ManagedStatisticsConfig config = new ManagedStatisticsConfig().setEnabled(true).setClusterId("test").setScopeFile(file.toFile());
            Clock clock = Clock.fixed(Instant.parse("2026-12-13T00:30:00Z"), UTC);
            ManagedStatisticsScope mapping = ManagedStatisticsScope.load(config, clock);
            KeyResult key = resolve(runner, writer, mapping, proxy, MAINTAIN);
            assertThat(key).isInstanceOf(ScopeKey.class);
            assertThat(resolve(runner, reader, mapping, proxy, READ)).isEqualTo(key);
            assertThat(resolve(runner, filtered, mapping, proxy, READ)).isEqualTo(Denial.ROW_FILTER);
            assertThat(resolve(runner, reader, mapping, proxy, READ)).isEqualTo(key);

            // Revoke before recreating the object. Identical DDL alone cannot detect this transition.
            Files.writeString(file, json.replace(rows, ""));
            assertThat(resolve(runner, reader, ManagedStatisticsScope.load(config, clock), proxy, READ)).isEqualTo(Denial.MISSING_MAPPING);
            server.execute("DROP TABLE tpch.scope_item");
            server.execute("CREATE TABLE tpch.scope_item LIKE tpch.item");
            assertThat(runner.execute(reader, "SELECT count(*) FROM scope_item").getOnlyValue()).isEqualTo(0L);
            Files.writeString(file, json.replace("load-1", "load-2"));
            assertThat(resolve(runner, reader, ManagedStatisticsScope.load(config, clock), proxy, READ)).isInstanceOf(ScopeKey.class).isNotEqualTo(key);
        }
    }

    private KeyResult resolve(QueryRunner runner, Session user, ManagedStatisticsScope mapping, String proxy, Operation operation)
    {
        return runner.inTransaction(user, session -> {
            TableHandle handle = runner.getPlannerContext().getMetadata().getTableHandle(session, new QualifiedObjectName("mysql", "tpch", "scope_item")).orElseThrow();
            // Exercise the real connector handle without installing the M08 metadata factory.
            ManagedStatisticsTarget target = metadata.getManagedStatisticsTarget(session.toConnectorSession(handle.catalogHandle()), handle.connectorHandle()).orElseThrow();
            Resolution resolution = mapping.resolve(runner.getAccessControl(), SecurityContext.of(session), handle.catalogHandle(), target, Optional.of(proxy), operation);
            return switch (resolution) {
                case Scope scope -> mapping.keyFor(target, scope);
                case Denial denial -> denial;
            };
        });
    }

    private static Session session(QueryRunner runner, String user)
    {
        return Session.builder(runner.getDefaultSession()).setIdentity(Identity.ofUser(user)).setOriginalIdentity(Identity.ofUser(user)).build();
    }

    private Optional<ManagedStatisticsTarget> target(ConnectorTableHandle handle)
    {
        return metadata.getManagedStatisticsTarget(SESSION, handle);
    }

    private static JdbcTableHandle table(String name)
    {
        return new JdbcTableHandle(TABLE, new RemoteTableName(Optional.of("tpch"), Optional.empty(), name), Optional.empty());
    }

    private static JdbcTableHandle project(List<JdbcColumnHandle> columns)
    {
        return new JdbcTableHandle(
                BASE.getRelationHandle(),
                TupleDomain.all(),
                List.of(),
                Optional.empty(),
                OptionalLong.empty(),
                Optional.of(columns),
                Optional.of(Set.of()),
                0,
                Optional.empty(),
                List.of());
    }

    private static JdbcTableHandle handle(JdbcRelationHandle relation, OptionalLong limit, Optional<Set<SchemaTableName>> references, Optional<String> authorization)
    {
        return new JdbcTableHandle(relation, TupleDomain.all(), List.of(), Optional.empty(), limit, Optional.empty(), references, 0, authorization, List.of());
    }
}

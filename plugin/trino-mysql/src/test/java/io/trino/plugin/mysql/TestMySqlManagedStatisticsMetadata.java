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

import io.trino.plugin.base.mapping.DefaultIdentifierMapping;
import io.trino.plugin.jdbc.BaseJdbcConfig;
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
import io.trino.plugin.jdbc.logging.RemoteQueryModifier;
import io.trino.spi.connector.ConnectorTableHandle;
import io.trino.spi.connector.ManagedStatisticsTarget;
import io.trino.spi.connector.ManagedStatisticsTarget.ColumnBinding;
import io.trino.spi.connector.SchemaTableName;
import io.trino.spi.predicate.TupleDomain;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.Set;

import static io.trino.spi.type.DoubleType.DOUBLE;
import static io.trino.testing.TestingConnectorSession.SESSION;
import static io.trino.type.InternalTypeManager.TESTING_TYPE_MANAGER;
import static org.assertj.core.api.Assertions.assertThat;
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
        metadata = new MySqlMetadata(client, Set.of());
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

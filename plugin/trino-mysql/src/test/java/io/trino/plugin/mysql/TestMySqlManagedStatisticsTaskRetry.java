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

import com.google.inject.Provides;
import com.google.inject.Singleton;
import io.trino.plugin.base.mapping.IdentifierMapping;
import io.trino.plugin.jdbc.BaseJdbcConfig;
import io.trino.plugin.jdbc.ConnectionFactory;
import io.trino.plugin.jdbc.JdbcPlugin;
import io.trino.plugin.jdbc.JdbcSplit;
import io.trino.plugin.jdbc.JdbcStatisticsConfig;
import io.trino.plugin.jdbc.JdbcTableHandle;
import io.trino.plugin.jdbc.QueryBuilder;
import io.trino.plugin.jdbc.credential.CredentialProvider;
import io.trino.plugin.jdbc.logging.RemoteQueryModifier;
import io.trino.spi.Node;
import io.trino.spi.connector.ConnectorSession;
import io.trino.spi.connector.ManagedStatisticsBinding.Source;
import io.trino.spi.connector.SchemaTableName;
import io.trino.spi.type.TypeManager;
import io.trino.testing.DistributedQueryRunner;
import org.junit.jupiter.api.Test;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static io.trino.plugin.mysql.TestMySqlManagedStatisticsIdentityVerifier.source;
import static io.trino.testing.TestingSession.testSessionBuilder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TestMySqlManagedStatisticsTaskRetry
{
    @Test
    void testBindingAcrossRetries()
            throws Exception
    {
        try (TestingMySqlServer server = new TestingMySqlServer();
                DistributedQueryRunner runner = DistributedQueryRunner.builder(testSessionBuilder().build())
                        .setWorkerCount(2)
                        .setCoordinatorProperties(Map.of("node-scheduler.include-coordinator", "false"))
                        .setExtraProperties(Map.of("retry-policy", "TASK", "task-retry-attempts-per-task", "1", "retry-initial-delay", "0s", "fault-tolerant-execution-task-memory", "1GB"))
                        .withExchange("filesystem")
                        .build()) {
            server.execute("CREATE TABLE tpch.item (id BIGINT, value_col BIGINT)");
            server.execute("INSERT INTO tpch.item VALUES (11, 100), (22, 200)");
            Source source = source(server);
            List<Attempt> attempts = new CopyOnWriteArrayList<>();
            AtomicBoolean failFirst = new AtomicBoolean(true);
            AtomicReference<MySqlManagedStatisticsIdentityVerifier> movedEndpoint = new AtomicReference<>();
            runner.installPlugin(new JdbcPlugin("protected_mysql", () -> new MySqlClientModule()
            {
                @Provides
                @Singleton
                public MySqlClient createClient(
                        BaseJdbcConfig config,
                        MySqlConfig mysql,
                        CredentialProvider credentials,
                        JdbcStatisticsConfig statistics,
                        ConnectionFactory connections,
                        QueryBuilder queries,
                        TypeManager types,
                        IdentifierMapping identifiers,
                        RemoteQueryModifier modifier,
                        Node node)
                        throws SQLException
                {
                    var verifier = MySqlManagedStatisticsIdentityVerifier.create(config, mysql, credentials, source);
                    return new MySqlClient(config, statistics, connections, queries, types, identifiers, modifier, verifier)
                    {
                        // Only this test catalog substitutes a controlled protected handle for a
                        // SELECT. Production registration and table execution belong to M08/M10.
                        @Override
                        public Optional<JdbcTableHandle> getTableHandle(ConnectorSession session, SchemaTableName name)
                        {
                            return super.getTableHandle(session, name).map(table -> (JdbcTableHandle) new MySqlMetadata(this, this, Set.of())
                                    .getManagedStatisticsBinding(session, table).orElseThrow().scanHandle());
                        }

                        @Override
                        protected Connection openVerifiedConnection(ConnectorSession session, String requiredSource)
                                throws SQLException
                        {
                            // Simulate an endpoint switch between attempts, without changing the plan.
                            if (!node.isCoordinator() && !failFirst.get() && movedEndpoint.get() != null) {
                                return movedEndpoint.get().openVerifiedConnection(session, requiredSource);
                            }
                            return super.openVerifiedConnection(session, requiredSource);
                        }

                        @Override
                        public Connection getConnection(ConnectorSession session, JdbcSplit split, JdbcTableHandle table)
                                throws SQLException
                        {
                            Connection connection = super.getConnection(session, split, table);
                            attempts.add(new Attempt(node.isCoordinator(), table, connection));
                            if (failFirst.compareAndSet(true, false)) {
                                connection.close();
                                throw new SQLException("Injected worker failure after source verification");
                            }
                            return connection;
                        }
                    };
                }
            }));
            runner.createCatalog("protected_mysql", "protected_mysql", Map.of(
                    "connection-url", server.getJdbcUrl(),
                    "connection-user", server.getUsername(),
                    "connection-password", server.getPassword()));
            var result = runner.executeWithPlan(runner.getDefaultSession(), "SELECT count(*) FROM protected_mysql.tpch.item");
            assertThat(result.result().getOnlyValue()).isEqualTo(2L);
            assertThat(runner.getCoordinator().getQueryManager().getFullQueryInfo(result.queryId()).getQueryStats().getFailedTasks()).isEqualTo(1);
            assertThat(attempts).hasSize(2);
            assertThat(attempts.getFirst().connection()).isNotSameAs(attempts.getLast().connection());
            String required = TestMySqlManagedStatisticsIdentityVerifier.verifier(server, source).constraint();
            for (Attempt attempt : attempts) {
                assertThat(attempt.coordinator()).isFalse();
                assertThat(attempt.table().isNamedRelation()).isFalse();
                assertThat(attempt.table().getRequiredSource()).contains(required);
                assertThat(attempt.connection().isClosed()).isTrue();
            }

            try (TestingMySqlServer other = new TestingMySqlServer()) {
                other.execute("CREATE TABLE tpch.item (id BIGINT, value_col BIGINT)");
                other.execute("INSERT INTO tpch.item VALUES (99, 999)");
                assertThat(source(other).instanceId()).isNotEqualTo(source.instanceId());
                List<Connection> rejected = new CopyOnWriteArrayList<>();
                movedEndpoint.set(new MySqlManagedStatisticsIdentityVerifier(source, _ -> {
                    Connection connection = other.createConnection();
                    rejected.add(connection);
                    return connection;
                }));
                failFirst.set(true);
                attempts.clear();
                assertThatThrownBy(() -> runner.execute("SELECT id FROM protected_mysql.tpch.item"))
                        .hasMessageContaining("Managed statistics connection identity mismatch");
                assertThat(attempts).hasSize(1);
                assertThat(attempts.getFirst().table().getRequiredSource()).contains(required);
                assertThat(attempts.getFirst().connection().isClosed()).isTrue();
                assertThat(rejected).hasSize(1);
                assertThat(rejected.getFirst().isClosed()).isTrue();
            }
        }
    }

    private record Attempt(boolean coordinator, JdbcTableHandle table, Connection connection) {}
}

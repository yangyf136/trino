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
import io.trino.plugin.jdbc.DefaultQueryBuilder;
import io.trino.plugin.jdbc.ForwardingConnection;
import io.trino.plugin.jdbc.JdbcColumnHandle;
import io.trino.plugin.jdbc.JdbcMetadataConfig;
import io.trino.plugin.jdbc.JdbcMetadataSessionProperties;
import io.trino.plugin.jdbc.JdbcPageSource;
import io.trino.plugin.jdbc.JdbcSplit;
import io.trino.plugin.jdbc.JdbcStatisticsConfig;
import io.trino.plugin.jdbc.JdbcTableHandle;
import io.trino.plugin.jdbc.RemoteTableName;
import io.trino.plugin.jdbc.ReusableConnectionFactory;
import io.trino.plugin.jdbc.credential.ExtraCredentialProvider;
import io.trino.plugin.jdbc.credential.StaticCredentialProvider;
import io.trino.plugin.jdbc.logging.RemoteQueryModifier;
import io.trino.spi.TrinoException;
import io.trino.spi.connector.AggregateFunction;
import io.trino.spi.connector.ConnectorSession;
import io.trino.spi.connector.ManagedStatisticsBinding;
import io.trino.spi.connector.ManagedStatisticsBinding.Source;
import io.trino.spi.connector.MemoryContext;
import io.trino.spi.connector.SchemaTableName;
import io.trino.spi.connector.SourcePage;
import io.trino.spi.expression.Variable;
import io.trino.spi.security.ConnectorIdentity;
import io.trino.testing.TestingConnectorSession;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static com.google.common.util.concurrent.MoreExecutors.newDirectExecutorService;
import static io.trino.plugin.jdbc.MetadataUtil.TABLE_CODEC;
import static io.trino.spi.type.BigintType.BIGINT;
import static io.trino.type.InternalTypeManager.TESTING_TYPE_MANAGER;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.TestInstance.Lifecycle.PER_CLASS;

@TestInstance(PER_CLASS)
public class TestMySqlManagedStatisticsIdentityVerifier
{
    private static final ConnectorSession SESSION = TestingConnectorSession.builder()
            .setPropertyMetadata(new JdbcMetadataSessionProperties(new JdbcMetadataConfig(), Optional.empty()).getSessionProperties())
            .build();
    private static final JdbcTableHandle TABLE = new JdbcTableHandle(
            new SchemaTableName("tpch", "item"),
            new RemoteTableName(Optional.of("tpch"), Optional.empty(), "item"),
            Optional.empty());
    private TestingMySqlServer server;
    private Source source;
    private MySqlClient client;

    @BeforeAll
    void setUp()
            throws SQLException
    {
        server = new TestingMySqlServer();
        server.execute("CREATE TABLE tpch.item (id BIGINT, value_col BIGINT)");
        server.execute("INSERT INTO tpch.item VALUES (11, 100), (22, 200)");
        source = source(server);
        client = client(verifier(server, source));
    }

    @AfterAll
    void tearDown()
    {
        server.close();
    }

    @Test
    void testCredentialOverride()
            throws SQLException
    {
        StaticCredentialProvider fixed = StaticCredentialProvider.of(server.getUsername(), server.getPassword());
        BaseJdbcConfig jdbc = new BaseJdbcConfig().setConnectionUrl(server.getJdbcUrl());
        MySqlConfig config = new MySqlConfig();
        // Reject even a same-name override and a password-only override before opening a connection.
        for (ExtraCredentialProvider provider : List.of(
                new ExtraCredentialProvider(Optional.of("user"), Optional.empty(), fixed),
                new ExtraCredentialProvider(Optional.empty(), Optional.of("password"), fixed),
                new ExtraCredentialProvider(Optional.of("user"), Optional.of("password"), fixed))) {
            assertThat(MySqlManagedStatisticsIdentityVerifier.create(jdbc, config, provider, source)).isEmpty();
        }
        assertThat(MySqlManagedStatisticsIdentityVerifier.create(jdbc, config, fixed, source)).isEmpty();
        ExtraCredentialProvider trusted = new ExtraCredentialProvider(Optional.empty(), Optional.empty(), fixed);
        for (String suffix : List.of("&user=" + server.getUsername(), "&autoReconnect=true", "&sessionVariables=unsafe", "&useConfigs=unsafe")) {
            assertThat(MySqlManagedStatisticsIdentityVerifier.create(jdbc.setConnectionUrl(server.getJdbcUrl() + suffix), config, trusted, source)).isEmpty();
        }
        assertThat(config.isAutoReconnect()).isTrue();
    }

    @Test
    void testUnknownProviderCannotClaimFixedCredentials()
            throws SQLException
    {
        StaticCredentialProvider dynamic = new StaticCredentialProvider(Optional.of(server.getUsername()), Optional.of(server.getPassword()))
        {
            @Override
            public Optional<String> getConnectionUser(Optional<ConnectorIdentity> identity)
            {
                return identity.map(ConnectorIdentity::getUser).or(() -> super.getConnectionUser(identity));
            }
        };
        assertThat(MySqlManagedStatisticsIdentityVerifier.create(
                new BaseJdbcConfig().setConnectionUrl(server.getJdbcUrl()),
                new MySqlConfig(),
                new ExtraCredentialProvider(Optional.empty(), Optional.empty(), dynamic),
                source)).isEmpty();
    }

    @Test
    void testProtectedStatisticsRequireVerifiedConnection()
    {
        JdbcTableHandle protectedTable = scan();
        MySqlClient unconfigured = client(Optional.empty());
        assertThatThrownBy(() -> unconfigured.getTableStatistics(SESSION, protectedTable))
                .isInstanceOf(TrinoException.class)
                .hasRootCauseMessage("Managed statistics source verification unavailable");
        assertThat(client.getTableStatistics(SESSION, protectedTable).getRowCount().isUnknown()).isFalse();
        assertThat(unconfigured.getTableStatistics(SESSION, TABLE).getRowCount().isUnknown()).isFalse();
    }

    @Test
    void testProtectedPushdownAndRetry()
            throws SQLException
    {
        MySqlMetadata metadata = metadata(client);
        ManagedStatisticsBinding binding = metadata.getManagedStatisticsBinding(SESSION, TABLE).orElseThrow();
        assertThat(binding.source()).isEqualTo(source);
        JdbcTableHandle scan = (JdbcTableHandle) binding.scanHandle();
        assertThat(metadata.getManagedStatisticsBinding(SESSION, scan)).isEmpty();
        JdbcColumnHandle id = scan.getColumns().orElseThrow().getFirst();
        JdbcTableHandle projection = (JdbcTableHandle) metadata.applyProjection(SESSION, scan, List.of(new Variable("id", BIGINT)), Map.of("id", id)).orElseThrow().getHandle();
        JdbcTableHandle count = (JdbcTableHandle) metadata.applyAggregation(
                SESSION,
                projection,
                List.of(new AggregateFunction("count", BIGINT, List.of(), List.of(), false, Optional.empty())),
                Map.of(),
                List.of(List.of())).orElseThrow().getHandle();
        assertThat(count.isNamedRelation()).isFalse();
        assertThat(scan.getRequiredSource()).isPresent();
        for (JdbcTableHandle handle : List.of(projection, count)) {
            assertThat(handle.getRequiredSource()).isEqualTo(scan.getRequiredSource());
            assertThat(TABLE_CODEC.toJson(handle)).doesNotContain(source.account(), source.instanceId().toString());
        }
        assertThat(read(client, roundTrip(projection))).containsExactlyInAnyOrder(11L, 22L);
        // Replay the same serialized task descriptor on a newly constructed worker client.
        assertThat(read(client, roundTrip(count))).containsExactly(2L);
        assertThat(read(client(verifier(server, source)), roundTrip(count))).containsExactly(2L);
        Source changed = new Source("source-2", source.instanceId(), source.account(), source.roles());
        assertRejected(client(verifier(server, changed)), roundTrip(count));
        assertRejected(client(Optional.empty()), roundTrip(projection));
    }

    @Test
    void testSameNameDifferentServer()
            throws SQLException
    {
        JdbcTableHandle scan = scan();
        try (TestingMySqlServer other = new TestingMySqlServer()) {
            other.execute("CREATE TABLE tpch.item (id BIGINT, value_col BIGINT)");
            other.execute("INSERT INTO tpch.item VALUES (99, 999)");
            Source replacement = source(other);
            assertThat(replacement.instanceId()).isNotEqualTo(source.instanceId());
            MySqlClient switched = client(verifier(other, source));
            assertThat(metadata(switched).getManagedStatisticsBinding(SESSION, TABLE)).isEmpty();
            assertRejected(switched, roundTrip(scan));
            assertRejected(client(verifier(other, replacement)), roundTrip(scan));
            // Check a rejected checkout really closed the connection on the wrong instance.
            Connection wrong = other.createConnection();
            Connection guarded = new ForwardingConnection()
            {
                @Override
                protected Connection delegate()
                {
                    return wrong;
                }

                @Override
                public PreparedStatement prepareStatement(String sql)
                {
                    throw new AssertionError("A rejected source must never prepare the scan");
                }
            };
            assertRejected(client(new MySqlManagedStatisticsIdentityVerifier(source, _ -> guarded)), scan);
            assertThat(wrong.isClosed()).isTrue();
            assertThat(read(client, roundTrip(scan))).containsExactlyInAnyOrder(11L, 22L);
        }
    }

    @Test
    void testReusedConnectionRoleDrift()
            throws SQLException
    {
        JdbcTableHandle scan = scan();
        try (Connection root = DriverManager.getConnection(server.getJdbcUrl(), "root", server.getPassword());
                Statement admin = root.createStatement()) {
            admin.execute("CREATE ROLE managed_reader");
            admin.execute("GRANT managed_reader TO '" + server.getUsername() + "'@'%'");
        }
        AtomicReference<Connection> physical = new AtomicReference<>();
        try (ReusableConnectionFactory pool = new ReusableConnectionFactory(_ -> {
            Connection connection = server.createConnection();
            physical.set(connection);
            return connection;
        })) {
            try (Connection borrowed = pool.openConnection(SESSION);
                    Statement statement = borrowed.createStatement()) {
                statement.execute("SET ROLE ALL");
            }
            Connection reused = physical.get();
            assertThat(reused.isClosed()).isFalse();
            MySqlClient worker = client(new MySqlManagedStatisticsIdentityVerifier(source, pool));
            assertRejected(worker, scan);
            assertThat(physical.get()).isSameAs(reused);
            assertThat(reused.isClosed()).isTrue();
            assertThat(read(worker, scan)).containsExactlyInAnyOrder(11L, 22L);
            assertThat(physical.get()).isNotSameAs(reused);
            assertThat(physical.get().isClosed()).isTrue();
        }
    }

    @Test
    void testUnsafeReconnectAndCancellation()
            throws SQLException
    {
        JdbcTableHandle scan = scan();
        Connection unsafe = DriverManager.getConnection(server.getJdbcUrl() + "&autoReconnect=true", server.getUsername(), server.getPassword());
        assertRejected(client(new MySqlManagedStatisticsIdentityVerifier(source, _ -> unsafe)), scan);
        assertThat(unsafe.isClosed()).isTrue();

        Connection cancelled = server.createConnection();
        MySqlClient worker = client(new MySqlManagedStatisticsIdentityVerifier(source, _ -> cancelled));
        try (var executor = newDirectExecutorService();
                JdbcPageSource pageSource = new JdbcPageSource(worker, executor, SESSION, new JdbcSplit(Optional.empty()), scan, scan.getColumns().orElseThrow(), MemoryContext.NO_LIMIT)) {
            assertThat(pageSource.isFinished()).isFalse();
        }
        assertThat(cancelled.isClosed()).isTrue();
    }

    @Test
    void testProxyAndUnknownIdentity()
            throws SQLException
    {
        MySqlManagedStatisticsIdentityVerifier verifier = verifier(server, source);
        String instanceId = source.instanceId().toString();
        String login = server.getUsername() + "@localhost";
        verifier.verifyIdentity(source.account(), source.roles(), null, instanceId, login);
        assertThatThrownBy(() -> verifier.verifyIdentity(source.account(), source.roles(), "proxy", instanceId, login)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> verifier.verifyIdentity(source.account(), source.roles(), null, null, login)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> verifier.verifyIdentity(source.account(), null, null, instanceId, login)).isInstanceOf(SQLException.class);
        assertThatThrownBy(() -> verifier.verifyIdentity(source.account(), source.roles(), null, instanceId, "other@localhost")).isInstanceOf(SQLException.class);
    }

    @Test
    void testDisconnectBeforeExecution()
            throws SQLException
    {
        JdbcTableHandle scan = scan();
        Connection connection = server.createConnection();
        MySqlClient worker = client(new MySqlManagedStatisticsIdentityVerifier(source, _ -> connection));
        try (var executor = newDirectExecutorService();
                JdbcPageSource pageSource = new JdbcPageSource(worker, executor, SESSION, new JdbcSplit(Optional.empty()), scan, scan.getColumns().orElseThrow(), MemoryContext.NO_LIMIT)) {
            connection.close();
            assertThatThrownBy(pageSource::getNextSourcePage).isInstanceOf(TrinoException.class);
        }
        assertThat(connection.isClosed()).isTrue();
        assertThat(read(client, roundTrip(scan))).containsExactlyInAnyOrder(11L, 22L);
    }

    @Test
    void testUnknownAccountAndRole()
    {
        for (Source invalid : List.of(
                new Source(source.version(), source.instanceId(), source.account() + "other", source.roles()),
                new Source(source.version(), source.instanceId(), source.account(), "other"))) {
            MySqlClient denied = client(new MySqlManagedStatisticsIdentityVerifier(invalid, _ -> server.createConnection()));
            assertThat(metadata(denied).getManagedStatisticsBinding(SESSION, TABLE)).isEmpty();
        }
    }

    static Source source(TestingMySqlServer server)
            throws SQLException
    {
        try (Connection connection = server.createConnection();
                Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT @@server_uuid")) {
            assertThat(result.next()).isTrue();
            // Establish the controlled catalog inputs. The scan must independently verify these.
            return new Source("source-1", UUID.fromString(result.getString(1)), server.getUsername() + "@%", "NONE");
        }
    }

    static MySqlManagedStatisticsIdentityVerifier verifier(TestingMySqlServer server, Source source)
            throws SQLException
    {
        return MySqlManagedStatisticsIdentityVerifier.create(
                new BaseJdbcConfig().setConnectionUrl(server.getJdbcUrl()),
                new MySqlConfig(),
                new ExtraCredentialProvider(Optional.empty(), Optional.empty(), StaticCredentialProvider.of(server.getUsername(), server.getPassword())),
                source).orElseThrow();
    }

    private MySqlClient client(MySqlManagedStatisticsIdentityVerifier verifier)
    {
        return client(Optional.of(verifier));
    }

    private MySqlClient client(Optional<MySqlManagedStatisticsIdentityVerifier> verifier)
    {
        return new MySqlClient(
                new BaseJdbcConfig(),
                new JdbcStatisticsConfig(),
                _ -> server.createConnection(),
                new DefaultQueryBuilder(RemoteQueryModifier.NONE),
                TESTING_TYPE_MANAGER,
                new DefaultIdentifierMapping(),
                RemoteQueryModifier.NONE,
                verifier);
    }

    private static MySqlMetadata metadata(MySqlClient client)
    {
        return new MySqlMetadata(client, client, Set.of());
    }

    private JdbcTableHandle scan()
    {
        return (JdbcTableHandle) metadata(client).getManagedStatisticsBinding(SESSION, TABLE).orElseThrow().scanHandle();
    }

    private static JdbcTableHandle roundTrip(JdbcTableHandle handle)
    {
        JdbcTableHandle copy = TABLE_CODEC.fromJson(TABLE_CODEC.toJson(handle));
        assertThat(copy.getRequiredSource()).isEqualTo(handle.getRequiredSource());
        return copy;
    }

    private static void assertRejected(MySqlClient worker, JdbcTableHandle handle)
    {
        // The page source constructor checks the actual connection before preparing the scan.
        assertThatThrownBy(() -> read(worker, handle)).isInstanceOf(TrinoException.class).hasRootCauseInstanceOf(SQLException.class);
    }

    private static List<Long> read(MySqlClient worker, JdbcTableHandle table)
    {
        List<Long> values = new ArrayList<>();
        try (var executor = newDirectExecutorService();
                JdbcPageSource pages = new JdbcPageSource(worker, executor, SESSION, new JdbcSplit(Optional.empty()), table, table.getColumns().orElseThrow(), MemoryContext.NO_LIMIT)) {
            while (!pages.isFinished()) {
                SourcePage page = pages.getNextSourcePage();
                if (page != null) {
                    for (int position = 0; position < page.getPositionCount(); position++) {
                        values.add(BIGINT.getLong(page.getBlock(0), position));
                    }
                }
            }
        }
        return values;
    }
}

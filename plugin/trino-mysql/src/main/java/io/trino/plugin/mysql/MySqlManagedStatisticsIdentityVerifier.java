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

import com.google.common.annotations.VisibleForTesting;
import com.google.common.hash.Hashing;
import com.mysql.cj.conf.PropertyKey;
import com.mysql.cj.jdbc.Driver;
import com.mysql.cj.jdbc.JdbcConnection;
import io.trino.plugin.jdbc.BaseJdbcConfig;
import io.trino.plugin.jdbc.ConnectionFactory;
import io.trino.plugin.jdbc.DriverConnectionFactory;
import io.trino.plugin.jdbc.credential.CredentialProvider;
import io.trino.plugin.jdbc.credential.ExtraCredentialProvider;
import io.trino.plugin.jdbc.credential.StaticCredentialProvider;
import io.trino.spi.connector.ConnectorSession;
import io.trino.spi.connector.ManagedStatisticsBinding.Source;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.List;
import java.util.Optional;
import java.util.Properties;
import java.util.regex.Pattern;

import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;

final class MySqlManagedStatisticsIdentityVerifier
{
    // Only a single endpoint and transport options are supported. Driver profiles, multi-host
    // failover, credentials, session variables and reconnect options in the URL are not safe here.
    private static final Pattern SINGLE_ENDPOINT = Pattern.compile(
            "jdbc:mysql://[a-zA-Z0-9._-]+(:[0-9]+)?/?(\\?(useSSL|allowPublicKeyRetrieval|sslMode)=[a-zA-Z_]+(&(useSSL|allowPublicKeyRetrieval|sslMode)=[a-zA-Z_]+)*)?");

    private final Source source;
    private final ConnectionFactory connections;
    private final String constraint;

    static Optional<MySqlManagedStatisticsIdentityVerifier> create(BaseJdbcConfig jdbc, MySqlConfig config, CredentialProvider credentials, Source source)
            throws SQLException
    {
        if (!(credentials instanceof ExtraCredentialProvider provider) || provider.fixedCredentials().isEmpty() ||
                !SINGLE_ENDPOINT.matcher(jdbc.getConnectionUrl()).matches()) {
            return Optional.empty();
        }
        StaticCredentialProvider fixed = provider.fixedCredentials().orElseThrow();
        Optional<String> user = fixed.getConnectionUser(Optional.empty());
        if (user.isEmpty() || user.orElseThrow().isBlank() || !source.account().startsWith(user.orElseThrow() + "@")) {
            return Optional.empty();
        }

        // Use a separate factory so disabling transparent reconnect cannot affect native traffic.
        Properties properties = MySqlClientModule.getConnectionProperties(config);
        properties.setProperty("autoReconnect", "false");
        properties.setProperty("autoReconnectForPools", "false");
        properties.setProperty("reconnectAtTxEnd", "false");
        ConnectionFactory connections = DriverConnectionFactory.builder(new Driver(), jdbc.getConnectionUrl(), fixed)
                .setConnectionProperties(properties)
                .build();
        return Optional.of(new MySqlManagedStatisticsIdentityVerifier(source, connections));
    }

    @VisibleForTesting
    MySqlManagedStatisticsIdentityVerifier(Source source, ConnectionFactory connections)
    {
        this.source = requireNonNull(source, "source is null");
        this.connections = requireNonNull(connections, "connections is null");
        // Workers compare the original binding with their own trusted catalog before connecting.
        var digest = Hashing.sha256().newHasher();
        for (String field : List.of(source.version(), source.instanceId().toString(), source.account(), source.roles())) {
            byte[] bytes = field.getBytes(UTF_8);
            digest.putInt(bytes.length).putBytes(bytes);
        }
        constraint = digest.hash().toString();
    }

    Source source()
    {
        return source;
    }

    String constraint()
    {
        return constraint;
    }

    Connection openVerifiedConnection(ConnectorSession session, String requiredSource)
            throws SQLException
    {
        if (!constraint.equals(requiredSource)) {
            throw new SQLException("Managed statistics source binding changed");
        }
        Connection connection = connections.openConnection(session);
        try {
            // Also marks a JDBC reusable connection dirty, preventing a rejected connection
            // from being put back in the query cache on close.
            connection.setReadOnly(true);
            verifyConnection(connection);
            return connection;
        }
        catch (SQLException | RuntimeException failure) {
            try {
                connection.close();
            }
            catch (SQLException | RuntimeException closeFailure) {
                failure.addSuppressed(closeFailure);
            }
            throw failure;
        }
    }

    private void verifyConnection(Connection connection)
            throws SQLException
    {
        var properties = connection.unwrap(JdbcConnection.class).getPropertySet();
        for (PropertyKey key : List.of(PropertyKey.autoReconnect, PropertyKey.autoReconnectForPools, PropertyKey.reconnectAtTxEnd)) {
            if (!Boolean.FALSE.equals(properties.getBooleanProperty(key).getValue())) {
                throw new SQLException("Unsafe managed statistics reconnect policy");
            }
        }

        // CURRENT_USER is the grant account. USER is only an additional login-name check.
        try (Statement statement = connection.createStatement();
                ResultSet result = statement.executeQuery("SELECT CURRENT_USER(), CURRENT_ROLE(), @@proxy_user, @@server_uuid, USER()")) {
            if (!result.next()) {
                throw new SQLException("Missing managed statistics connection identity");
            }
            verifyIdentity(result.getString(1), result.getString(2), result.getString(3), result.getString(4), result.getString(5));
            if (result.next()) {
                throw new SQLException("Ambiguous managed statistics connection identity");
            }
        }
    }

    @VisibleForTesting
    void verifyIdentity(String account, String roles, String proxy, String instanceId, String login)
            throws SQLException
    {
        if (!source.account().equals(account) || !source.roles().equals(roles) || proxy != null ||
                !source.instanceId().toString().equals(instanceId) || !matchesLogin(login)) {
            throw new SQLException("Managed statistics connection identity mismatch");
        }
    }

    private boolean matchesLogin(String login)
    {
        int separator = source.account().lastIndexOf('@');
        return separator > 0 && login != null && login.lastIndexOf('@') == separator &&
                login.startsWith(source.account().substring(0, separator + 1));
    }
}

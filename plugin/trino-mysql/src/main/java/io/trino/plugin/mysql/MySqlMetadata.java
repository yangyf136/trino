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

import com.google.common.collect.ImmutableList;
import io.trino.plugin.jdbc.DefaultJdbcMetadata;
import io.trino.plugin.jdbc.JdbcClient;
import io.trino.plugin.jdbc.JdbcColumnHandle;
import io.trino.plugin.jdbc.JdbcNamedRelationHandle;
import io.trino.plugin.jdbc.JdbcQueryEventListener;
import io.trino.plugin.jdbc.JdbcTableHandle;
import io.trino.plugin.jdbc.RemoteTableName;
import io.trino.spi.TrinoException;
import io.trino.spi.connector.ConnectorSession;
import io.trino.spi.connector.ConnectorTableHandle;
import io.trino.spi.connector.ManagedStatisticsBinding;
import io.trino.spi.connector.ManagedStatisticsTarget;
import io.trino.spi.connector.ManagedStatisticsTarget.ColumnBinding;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static java.util.Objects.requireNonNull;

public final class MySqlMetadata
        extends DefaultJdbcMetadata
{
    // Native column caching uses the logical name and can conflate two remote objects.
    // Keep the transaction client for inherited operations and inspect the exact source here.
    private final MySqlClient sourceClient;

    public MySqlMetadata(JdbcClient transactionClient, MySqlClient sourceClient, Set<JdbcQueryEventListener> listeners)
    {
        super(transactionClient, true, listeners);
        this.sourceClient = requireNonNull(sourceClient, "sourceClient is null");
    }

    @Override
    public Optional<ManagedStatisticsTarget> getManagedStatisticsTarget(ConnectorSession session, ConnectorTableHandle tableHandle)
    {
        if (!isBaseTable(tableHandle)) {
            return Optional.empty();
        }
        try (Connection connection = sourceClient.getConnection(session)) {
            return describe(session, (JdbcTableHandle) tableHandle, connection);
        }
        catch (SQLException | TrinoException _) {
            return Optional.empty();
        }
    }

    @Override
    public Optional<ManagedStatisticsBinding> getManagedStatisticsBinding(ConnectorSession session, ConnectorTableHandle tableHandle)
    {
        if (!isBaseTable(tableHandle) || sourceClient.statisticsVerifier().isEmpty()) {
            return Optional.empty();
        }
        MySqlManagedStatisticsIdentityVerifier verifier = sourceClient.statisticsVerifier().orElseThrow();
        JdbcTableHandle table = (JdbcTableHandle) tableHandle;
        try (Connection connection = verifier.openVerifiedConnection(session, verifier.constraint())) {
            return describe(session, table, connection).map(target -> {
                // Pin the checked columns as well, so JDBC never repopulates them from a name-only cache.
                List<JdbcColumnHandle> columns = target.columns().stream()
                        .flatMap(column -> column.handle().stream())
                        .map(JdbcColumnHandle.class::cast)
                        .toList();
                return new ManagedStatisticsBinding(target, verifier.source(), table.withRequiredSource(verifier.constraint(), columns));
            });
        }
        catch (SQLException | TrinoException _) {
            // An unavailable or changed source must not produce a handle for collection.
            return Optional.empty();
        }
    }

    private static boolean isBaseTable(ConnectorTableHandle tableHandle)
    {
        // isSynthetic covers query relations, constraints, ordering and limits, but not
        // unknown dependencies, impersonation or synthetic column provenance.
        if (!(tableHandle instanceof JdbcTableHandle table) ||
                table.isSynthetic() ||
                table.getOtherReferencedTables().filter(Set::isEmpty).isEmpty() ||
                table.getAuthorization().isPresent() ||
                table.getNextSyntheticColumnId() != 0 ||
                !table.getUpdateAssignments().isEmpty()) {
            return false;
        }

        RemoteTableName remote = table.asPlainTable().getRemoteTableName();
        return remote.getCatalogName().isPresent() && remote.getSchemaName().isEmpty() && table.getRequiredSource().isEmpty();
    }

    private Optional<ManagedStatisticsTarget> describe(ConnectorSession session, JdbcTableHandle table, Connection connection)
            throws SQLException
    {
        JdbcNamedRelationHandle relation = table.asPlainTable();
        RemoteTableName remote = relation.getRemoteTableName();
        List<String> names = baseColumnNames(connection, remote);
        if (names.isEmpty()) {
            return Optional.empty();
        }
        // JDBC may silently omit unsupported types. A partial schema cannot prove
        // the full fingerprint or support a complete access-control check.
        List<JdbcColumnHandle> original = sourceClient.readVerifiedColumns(session, connection, relation.getSchemaTableName(), remote);
        if (!names.equals(original.stream().map(JdbcColumnHandle::getColumnName).toList())) {
            return Optional.empty();
        }
        Map<String, JdbcColumnHandle> projected = new HashMap<>();
        for (JdbcColumnHandle column : table.getColumns().orElse(original)) {
            if (projected.put(column.getColumnName(), column) != null) {
                return Optional.empty();
            }
        }

        ImmutableList.Builder<ColumnBinding> bindings = ImmutableList.builder();
        for (JdbcColumnHandle column : original) {
            // JdbcColumnHandle.equals compares names alone. Verify the actual type before binding.
            JdbcColumnHandle current = projected.remove(column.getColumnName());
            if (current != null && (!current.getColumnType().equals(column.getColumnType()) ||
                    !current.getJdbcTypeHandle().equals(column.getJdbcTypeHandle()) ||
                    !current.getTimeZone().equals(column.getTimeZone()))) {
                return Optional.empty();
            }
            bindings.add(new ColumnBinding(column.getColumnName(), column.getColumnType(), Optional.ofNullable(current)));
        }
        if (!projected.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new ManagedStatisticsTarget(relation.getSchemaTableName(), remote.getCatalogName(), remote.getSchemaName(), remote.getTableName(), bindings.build()));
    }

    private static List<String> baseColumnNames(Connection connection, RemoteTableName remote)
            throws SQLException
    {
        // A named JDBC handle can also denote a view. MySQL exposes a single unnamed
        // partition for an unpartitioned table. Check exact spelling despite metadata collations.
        String sql =
                """
                SELECT t.table_schema, t.table_name, c.column_name
                FROM information_schema.tables t
                JOIN information_schema.partitions p USING (table_schema, table_name)
                JOIN information_schema.columns c USING (table_schema, table_name)
                WHERE t.table_schema = ? AND t.table_name = ?
                  AND t.table_type = 'BASE TABLE' AND p.partition_name IS NULL
                ORDER BY c.ordinal_position
                """;
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, remote.getCatalogName().orElseThrow());
            statement.setString(2, remote.getTableName());
            try (ResultSet result = statement.executeQuery()) {
                ImmutableList.Builder<String> names = ImmutableList.builder();
                while (result.next()) {
                    if (!remote.getCatalogName().orElseThrow().equals(result.getString(1)) || !remote.getTableName().equals(result.getString(2))) {
                        return ImmutableList.of();
                    }
                    names.add(result.getString(3));
                }
                return names.build();
            }
        }
    }
}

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

public final class MySqlMetadata
        extends DefaultJdbcMetadata
{
    private final JdbcClient client;

    public MySqlMetadata(JdbcClient client, Set<JdbcQueryEventListener> listeners)
    {
        super(client, true, listeners);
        this.client = client;
    }

    @Override
    public Optional<ManagedStatisticsTarget> getManagedStatisticsTarget(ConnectorSession session, ConnectorTableHandle tableHandle)
    {
        // isSynthetic covers query relations, constraints, ordering and limits, but not
        // unknown dependencies, impersonation or synthetic column provenance.
        if (!(tableHandle instanceof JdbcTableHandle table) ||
                table.isSynthetic() ||
                table.getOtherReferencedTables().filter(Set::isEmpty).isEmpty() ||
                table.getAuthorization().isPresent() ||
                table.getNextSyntheticColumnId() != 0 ||
                !table.getUpdateAssignments().isEmpty()) {
            return Optional.empty();
        }

        JdbcNamedRelationHandle relation = table.asPlainTable();
        RemoteTableName remote = relation.getRemoteTableName();
        if (remote.getCatalogName().isEmpty() || remote.getSchemaName().isPresent()) {
            return Optional.empty();
        }

        try {
            if (!isBaseTable(session, remote)) {
                return Optional.empty();
            }
            List<JdbcColumnHandle> original = client.getColumns(session, relation.getSchemaTableName(), remote);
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
        catch (SQLException | TrinoException _) {
            // A failed metadata lookup cannot establish eligibility. Native statistics remain available.
            return Optional.empty();
        }
    }

    private boolean isBaseTable(ConnectorSession session, RemoteTableName remote)
            throws SQLException
    {
        // A named JDBC handle can also denote a view. MySQL exposes a single unnamed
        // partition for an unpartitioned table. Check exact spelling despite metadata collations.
        String sql =
                """
                SELECT t.table_schema, t.table_name
                FROM information_schema.tables t
                JOIN information_schema.partitions p USING (table_schema, table_name)
                WHERE t.table_schema = ? AND t.table_name = ?
                  AND t.table_type = 'BASE TABLE' AND p.partition_name IS NULL
                """;
        try (Connection connection = client.getConnection(session);
                PreparedStatement statement = connection.prepareStatement(sql)) {
            statement.setString(1, remote.getCatalogName().orElseThrow());
            statement.setString(2, remote.getTableName());
            try (ResultSet result = statement.executeQuery()) {
                return result.next() &&
                        remote.getCatalogName().orElseThrow().equals(result.getString(1)) &&
                        remote.getTableName().equals(result.getString(2)) &&
                        !result.next();
            }
        }
    }
}

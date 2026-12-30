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

import com.google.common.collect.ImmutableList;
import io.trino.managedstats.ManagedStatisticsScope.ObjectAlias;
import io.trino.managedstats.ManagedStatisticsScope.ObjectVersion;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;
import io.trino.managedstats.ManagedStatisticsScope.SourceObject;
import io.trino.managedstats.PostgresManagedStatisticsStore.ConnectionFactory;
import io.trino.managedstats.PostgresManagedStatisticsStore.Deadline;
import tools.jackson.databind.json.JsonMapper;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static io.trino.managedstats.PostgresManagedStatisticsStore.READ_TIMEOUT;
import static io.trino.managedstats.PostgresManagedStatisticsStore.WRITE_TIMEOUT;
import static java.sql.Connection.TRANSACTION_READ_COMMITTED;
import static java.util.Collections.nCopies;
import static java.util.Objects.requireNonNull;

final class PostgresManagedStatisticsObjectStore
        implements ManagedStatisticsObjectManager
{
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private final ConnectionFactory connections;

    PostgresManagedStatisticsObjectStore(ConnectionFactory connections)
    {
        this.connections = requireNonNull(connections, "connections is null");
    }

    @Override
    public ObjectVersion register(List<Scope> aliases)
            throws SQLException
    {
        List<Scope> scopes = ImmutableList.copyOf(aliases);
        Scope first = scopes.getFirst();
        SourceObject object = first.object();
        String names = names(scopes);
        return change((connection, deadline) -> {
            // The frozen registry includes rename destinations that do not exist yet.
            // Do not let an administrator create a new binding around an in-flight change.
            try (PreparedStatement check = connection.prepareStatement(
                    """
                    SELECT 1 FROM managed_stats.object_state
                    WHERE cluster_id = ? AND (operation_id IS NOT NULL OR (state = 'ACTIVE' AND aliases @> ?::jsonb))
                    """)) {
                check.setString(1, object.clusterId());
                for (Scope scope : scopes) {
                    ObjectAlias alias = scope.alias();
                    check.setString(2, selector(new Target(alias.catalog(), Optional.of(alias.schema()), Optional.of(alias.table()))));
                    deadline.applyTo(connection);
                    try (ResultSet result = check.executeQuery()) {
                        if (result.next()) {
                            throw new SQLException("Pending change or existing statistics alias");
                        }
                    }
                }
            }
            try (PreparedStatement insert = connection.prepareStatement(
                    """
                    INSERT INTO managed_stats.object_state AS o
                        (cluster_id, source_version, instance_id, remote_catalog, remote_schema, remote_table, data_epoch, aliases, state)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?::jsonb, 'ACTIVE')
                    ON CONFLICT (cluster_id, instance_id, remote_catalog, remote_schema, remote_table) DO UPDATE SET
                        source_version = EXCLUDED.source_version, data_epoch = EXCLUDED.data_epoch,
                        aliases = EXCLUDED.aliases, state = 'ACTIVE', object_epoch = o.object_epoch + 1
                    WHERE o.state = 'INVALID'
                    RETURNING object_id, object_epoch
                    """)) {
                bind(insert, first);
                insert.setString(8, names);
                deadline.applyTo(connection);
                try (ResultSet result = insert.executeQuery()) {
                    if (!result.next()) {
                        throw new SQLException("Statistics object must be invalidated before rebinding");
                    }
                    return new ObjectVersion(object, result.getObject(1, UUID.class), result.getLong(2));
                }
            }
        });
    }

    private static String names(List<Scope> scopes)
    {
        Scope first = scopes.getFirst();
        checkArgument(scopes.stream().allMatch(scope -> first.object().equals(scope.object()) && first.dataEpoch().equals(scope.dataEpoch())),
                "Aliases must identify one frozen source object");
        return JSON.writeValueAsString(scopes.stream().map(Scope::alias).distinct().collect(toImmutableList()));
    }

    private static void bind(PreparedStatement statement, Scope scope)
            throws SQLException
    {
        SourceObject object = scope.object();
        statement.setString(1, object.clusterId());
        statement.setString(2, object.sourceBindingVersion());
        statement.setObject(3, object.instanceId());
        statement.setString(4, object.remoteCatalog().orElse(null));
        statement.setString(5, object.remoteSchema().orElse(null));
        statement.setString(6, object.remoteTable());
        statement.setString(7, scope.dataEpoch());
    }

    @Override
    public Optional<ObjectVersion> resolve(Scope scope)
            throws SQLException
    {
        Deadline deadline = Deadline.after(READ_TIMEOUT);
        try (Connection connection = connections.open(deadline.remainingMillis());
                PreparedStatement select = connection.prepareStatement(
                        """
                        SELECT object_id, object_epoch FROM managed_stats.object_state
                        WHERE cluster_id = ? AND source_version = ? AND instance_id = ?
                          AND remote_catalog IS NOT DISTINCT FROM ? AND remote_schema IS NOT DISTINCT FROM ?
                          AND remote_table = ? AND data_epoch = ? AND aliases @> ?::jsonb AND state = 'ACTIVE'
                        """)) {
            bind(select, scope);
            select.setString(8, names(List.of(scope)));
            deadline.applyTo(connection);
            try (ResultSet result = select.executeQuery()) {
                deadline.remainingMillis();
                if (!result.next()) {
                    return Optional.empty();
                }
                return Optional.of(new ObjectVersion(scope.object(), result.getObject(1, UUID.class), result.getLong(2)));
            }
        }
    }

    enum Validity
    {
        ACTIVE,
        INVALIDATED,
        UNKNOWN,
    }

    static String aliasJson(ScopeKey key)
    {
        return JSON.writeValueAsString(List.of(key.alias()));
    }

    static Validity validity(ResultSet row, ScopeKey key)
            throws SQLException
    {
        if (row.getObject("object_id") == null) {
            // Absence is not evidence of an epoch advance, nor permission to recreate a row.
            return Validity.UNKNOWN;
        }
        if (row.getLong("object_epoch") > key.version().objectEpoch() || !"ACTIVE".equals(row.getString("state"))) {
            return Validity.INVALIDATED;
        }
        if (decodeVersion(row).filter(key.version()::equals).isEmpty() ||
                !row.getBoolean("registered") ||
                !key.dataEpoch().equals(row.getString("data_epoch"))) {
            return Validity.UNKNOWN;
        }
        return Validity.ACTIVE;
    }

    // Always use the caller's transaction. A separate preflight connection would leave a race
    // between verification and the INSERT path of ON CONFLICT, especially after cleanup.
    static Validity lockAndVerify(Connection connection, ScopeKey key, Deadline deadline)
            throws SQLException
    {
        try (PreparedStatement lock = connection.prepareStatement(
                """
                SELECT o.*, aliases @> ?::jsonb AS registered FROM managed_stats.object_state o
                WHERE object_id = ? FOR UPDATE
                """)) {
            lock.setString(1, aliasJson(key));
            lock.setObject(2, key.version().objectId());
            deadline.applyTo(connection);
            try (ResultSet result = lock.executeQuery()) {
                return result.next() ? validity(result, key) : Validity.UNKNOWN;
            }
        }
    }

    private static String selector(Target target)
    {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("catalog", target.catalog());
        target.schema().ifPresent(value -> fields.put("schema", value));
        target.table().ifPresent(value -> fields.put("table", value));
        return JSON.writeValueAsString(List.of(fields));
    }

    @Override
    public ChangeResult beginChange(String clusterId, List<Target> targets)
    {
        UUID operationId = UUID.randomUUID();
        checkArgument(!targets.isEmpty() && !clusterId.isBlank(), "Missing change targets");
        try {
            return change((connection, deadline) -> invalidate(connection, deadline, operationId, clusterId, ImmutableList.copyOf(targets)));
        }
        catch (SQLException failure) {
            // Includes commit and close failures. The caller must not send the source DDL.
            return new Blocked(operationId, failure);
        }
    }

    private static Change invalidate(Connection connection, Deadline deadline, UUID operationId, String clusterId, List<Target> targets)
            throws SQLException
    {
        String sql =
                """
                SELECT * FROM managed_stats.object_state
                WHERE cluster_id = ? AND state <> 'INVALID' AND (%s)
                ORDER BY object_id FOR UPDATE
                """.formatted(String.join(" OR ", nCopies(targets.size(), "aliases @> ?::jsonb")));
        ImmutableList.Builder<ObjectVersion> versions = ImmutableList.builder();
        try (PreparedStatement select = connection.prepareStatement(sql)) {
            select.setString(1, clusterId);
            for (int index = 0; index < targets.size(); index++) {
                select.setString(index + 2, selector(targets.get(index)));
            }
            deadline.applyTo(connection);
            try (ResultSet result = select.executeQuery()) {
                while (result.next()) {
                    if (!result.getString("state").equals("ACTIVE")) {
                        throw new SQLException("Statistics change already pending");
                    }
                    versions.add(requireVersion(result));
                }
            }
        }
        List<ObjectVersion> affected = versions.build();
        if (affected.isEmpty()) {
            throw new SQLException("No active statistics object for managed change");
        }
        ImmutableList.Builder<ObjectVersion> advanced = ImmutableList.builder();
        try (PreparedStatement update = connection.prepareStatement(
                """
                UPDATE managed_stats.object_state
                SET state = 'INVALIDATING', operation_id = ?, object_epoch = object_epoch + 1
                WHERE object_id = ? RETURNING object_epoch
                """)) {
            update.setObject(1, operationId);
            for (ObjectVersion version : affected) {
                update.setObject(2, version.objectId());
                deadline.applyTo(connection);
                try (ResultSet result = update.executeQuery()) {
                    if (!result.next()) {
                        throw new SQLException("Missing locked statistics object");
                    }
                    advanced.add(new ObjectVersion(version.object(), version.objectId(), result.getLong(1)));
                }
            }
        }
        return new Change(operationId, advanced.build());
    }

    private static ObjectVersion requireVersion(ResultSet row)
            throws SQLException
    {
        // A control transaction must never continue with a partial set of affected objects.
        return decodeVersion(row).orElseThrow(() -> new SQLException("Invalid statistics object registration"));
    }

    private static Optional<ObjectVersion> decodeVersion(ResultSet row)
            throws SQLException
    {
        String cluster = row.getString("cluster_id");
        String source = row.getString("source_version");
        UUID instance = row.getObject("instance_id", UUID.class);
        Optional<String> catalog = Optional.ofNullable(row.getString("remote_catalog"));
        Optional<String> schema = Optional.ofNullable(row.getString("remote_schema"));
        String table = row.getString("remote_table");
        UUID id = row.getObject("object_id", UUID.class);
        long epoch = row.getLong("object_epoch");
        try {
            // Nonempty database fields can still be blank. Isolate these rows without hiding JDBC failures.
            SourceObject object = new SourceObject(cluster, source, instance, catalog, schema, table);
            return Optional.of(new ObjectVersion(object, id, epoch));
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    @Override
    public List<Pending> pendingChanges(String clusterId)
            throws SQLException
    {
        Deadline deadline = Deadline.after(READ_TIMEOUT);
        try (Connection connection = connections.open(deadline.remainingMillis());
                PreparedStatement select = connection.prepareStatement(
                        """
                        SELECT * FROM managed_stats.object_state
                        WHERE cluster_id = ? AND operation_id IS NOT NULL ORDER BY operation_id, object_id
                        """)) {
            select.setString(1, clusterId);
            deadline.applyTo(connection);
            Map<UUID, List<ObjectVersion>> changes = new LinkedHashMap<>();
            Map<UUID, Boolean> quarantined = new LinkedHashMap<>();
            try (ResultSet result = select.executeQuery()) {
                while (result.next()) {
                    UUID id = result.getObject("operation_id", UUID.class);
                    changes.computeIfAbsent(id, _ -> new ArrayList<>()).add(requireVersion(result));
                    quarantined.put(id, result.getString("state").equals("QUARANTINED"));
                }
            }
            deadline.remainingMillis();
            return changes.entrySet().stream()
                    .map(entry -> new Pending(new Change(entry.getKey(), entry.getValue()), quarantined.get(entry.getKey())))
                    .collect(toImmutableList());
        }
    }

    @Override
    public void completeChange(Change change, Map<UUID, List<Scope>> verified)
            throws SQLException
    {
        finish(change, "INVALIDATING", Optional.of(verified));
    }

    @Override
    public void quarantine(Change change)
            throws SQLException
    {
        finish(change, "INVALIDATING", Optional.empty());
    }

    @Override
    public void reconcile(Change change, Map<UUID, List<Scope>> verified)
            throws SQLException
    {
        finish(change, "QUARANTINED", Optional.of(verified));
    }

    private void finish(Change change, String expectedState, Optional<Map<UUID, List<Scope>>> verified)
            throws SQLException
    {
        change((connection, deadline) -> {
            // Match the entire set, not just the first object in a rename or a cascading DROP.
            try (PreparedStatement select = connection.prepareStatement(
                    """
                    SELECT * FROM managed_stats.object_state WHERE operation_id = ? AND state = ? ORDER BY object_id FOR UPDATE
                    """)) {
                select.setObject(1, change.operationId());
                select.setString(2, expectedState);
                deadline.applyTo(connection);
                ImmutableList.Builder<ObjectVersion> locked = ImmutableList.builder();
                try (ResultSet result = select.executeQuery()) {
                    while (result.next()) {
                        locked.add(requireVersion(result));
                    }
                }
                if (!locked.build().equals(change.objects()) || verified.isPresent() && verified.get().size() != change.objects().size()) {
                    throw new SQLException("Stale or incomplete statistics change");
                }
            }
            for (ObjectVersion version : change.objects()) {
                UUID id = version.objectId();
                if (verified.isEmpty()) {
                    try (PreparedStatement update = connection.prepareStatement("UPDATE managed_stats.object_state SET state = 'QUARANTINED' WHERE object_id = ?")) {
                        update.setObject(1, id);
                        deadline.applyTo(connection);
                        requireUpdate(update);
                    }
                    continue;
                }
                List<Scope> scopes = verified.get().get(id);
                if (scopes == null || !scopes.isEmpty() && !scopes.getFirst().object().equals(version.object())) {
                    throw new SQLException("Missing or mismatched source verification");
                }
                // Changed names, sources or load epochs require explicit removal and registration.
                try (PreparedStatement update = connection.prepareStatement(
                        """
                        UPDATE managed_stats.object_state SET state = ?, operation_id = NULL WHERE object_id = ?
                          AND (? OR (data_epoch = ? AND aliases @> ?::jsonb AND aliases <@ ?::jsonb))
                        """)) {
                    String aliases = scopes.isEmpty() ? "[]" : names(scopes);
                    update.setString(1, scopes.isEmpty() ? "INVALID" : "ACTIVE");
                    update.setObject(2, id);
                    update.setBoolean(3, scopes.isEmpty());
                    update.setString(4, scopes.isEmpty() ? null : scopes.getFirst().dataEpoch());
                    update.setString(5, aliases);
                    update.setString(6, aliases);
                    deadline.applyTo(connection);
                    requireUpdate(update);
                }
            }
            return null;
        });
    }

    private static void requireUpdate(PreparedStatement statement)
            throws SQLException
    {
        if (statement.executeUpdate() != 1) {
            throw new SQLException("Statistics registration no longer matches");
        }
    }

    @Override
    public int cleanInvalidated(UUID objectId, int limit)
            throws SQLException
    {
        checkArgument(limit > 0, "Invalid cleanup size");
        Deadline deadline = Deadline.after(WRITE_TIMEOUT);
        try (Connection connection = connections.open(deadline.remainingMillis());
                PreparedStatement delete = connection.prepareStatement(
                        """
                        DELETE FROM managed_stats.current_table_stats WHERE scope_key IN (
                            SELECT s.scope_key FROM managed_stats.current_table_stats s
                            JOIN managed_stats.object_state o ON o.object_id = s.object_id
                            WHERE s.object_id = ? AND s.object_epoch < o.object_epoch
                            ORDER BY s.object_epoch, s.scope_key LIMIT ? FOR UPDATE OF s SKIP LOCKED)
                        """)) {
            delete.setObject(1, objectId);
            delete.setInt(2, limit);
            deadline.applyTo(connection);
            return delete.executeUpdate();
        }
    }

    private <T> T change(Transaction<T> work)
            throws SQLException
    {
        Deadline deadline = Deadline.after(WRITE_TIMEOUT);
        try (Connection connection = connections.open(deadline.remainingMillis())) {
            deadline.applyTo(connection);
            connection.setTransactionIsolation(TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            // Serialize registry edits (including phantom aliases) only for the short local
            // transaction. SELECT FOR UPDATE by a publisher conflicts on the affected rows.
            try (PreparedStatement lock = connection.prepareStatement("LOCK TABLE managed_stats.object_state IN SHARE ROW EXCLUSIVE MODE")) {
                deadline.applyTo(connection);
                lock.execute();
                T result = work.execute(connection, deadline);
                deadline.applyTo(connection);
                connection.commit();
                deadline.remainingMillis();
                return result;
            }
        }
    }

    @FunctionalInterface
    private interface Transaction<T>
    {
        T execute(Connection connection, Deadline deadline)
                throws SQLException;
    }
}

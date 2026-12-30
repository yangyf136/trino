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
import io.trino.managedstats.ManagedStatisticsScope.ObjectVersion;
import io.trino.managedstats.ManagedStatisticsScope.Scope;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static java.util.Objects.requireNonNull;

/**
 * Coordinator contract for a frozen registry. Only the maintenance path may register
 * or change objects. Ordinary lookups never create bindings or issue generations.
 */
public interface ManagedStatisticsObjectManager
{
    // Register every verified logical alias together, after freezing external changes.
    ObjectVersion register(List<Scope> aliases)
            throws SQLException;

    Optional<ObjectVersion> resolve(Scope scope)
            throws SQLException;

    // Only a freshly returned Change permits the caller to send the source DDL.
    ChangeResult beginChange(String clusterId, List<Target> targets);

    // Provide one entry per affected object: all reverified aliases, or an empty list for removal.
    // Even a confirmed source failure must use the new epoch.
    void completeChange(Change change, Map<UUID, List<Scope>> verified)
            throws SQLException;

    void quarantine(Change change)
            throws SQLException;

    // Recovery must first fence an interrupted operation with quarantine. Never replay the DDL.
    List<Pending> pendingChanges(String clusterId)
            throws SQLException;

    void reconcile(Change change, Map<UUID, List<Scope>> verified)
            throws SQLException;

    int cleanInvalidated(UUID objectId, int limit)
            throws SQLException;

    /**
     * A catalog, a schema, or an exact table. Rename callers include both names.
     */
    record Target(String catalog, Optional<String> schema, Optional<String> table)
    {
        public Target
        {
            checkArgument(!catalog.isBlank() && schema.stream().noneMatch(String::isBlank) && table.stream().noneMatch(String::isBlank), "Empty name");
            checkArgument(table.isEmpty() || schema.isPresent(), "Table requires schema");
        }
    }

    sealed interface ChangeResult
            permits Blocked, Change {}

    // A lost acknowledgement is also a veto. Inspect pendingChanges by operationId.
    record Blocked(UUID operationId, SQLException cause)
            implements ChangeResult {}

    record Change(UUID operationId, List<ObjectVersion> objects)
            implements ChangeResult
    {
        public Change
        {
            requireNonNull(operationId, "operationId is null");
            objects = ImmutableList.copyOf(objects);
            checkArgument(!objects.isEmpty(), "No registered objects");
        }
    }

    record Pending(Change change, boolean quarantined) {}
}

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
package io.trino.spi.connector;

import io.trino.spi.type.Type;

import java.util.List;
import java.util.Optional;

import static io.trino.spi.connector.SchemaUtil.checkNotEmpty;
import static java.util.Objects.requireNonNull;

/**
 * Coordinator-only description of an unchanged, full-table row set. Remote name components
 * retain their original spelling. A missing component is distinct from an empty identifier.
 * The connector must return empty for any relation it cannot prove has this scope.
 */
public record ManagedStatisticsTarget(
        SchemaTableName table,
        Optional<String> remoteCatalog,
        Optional<String> remoteSchema,
        String remoteTable,
        List<ColumnBinding> columns)
{
    public ManagedStatisticsTarget
    {
        requireNonNull(table, "table is null");
        requireNonNull(remoteCatalog, "remoteCatalog is null");
        requireNonNull(remoteSchema, "remoteSchema is null");
        checkNotEmpty(remoteTable, "remoteTable");
        columns = List.copyOf(columns);
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("columns is empty");
        }
    }

    /**
     * One entry per original column, in source order. A projection clears the query-local handle
     * of each omitted column while preserving the full schema for identity and permission checks.
     */
    public record ColumnBinding(String name, Type type, Optional<ColumnHandle> handle)
    {
        public ColumnBinding
        {
            checkNotEmpty(name, "name");
            requireNonNull(type, "type is null");
            requireNonNull(handle, "handle is null");
        }
    }
}

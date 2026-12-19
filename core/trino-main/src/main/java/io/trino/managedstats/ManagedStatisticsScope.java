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

import com.google.common.hash.Hashing;
import com.google.common.io.ByteArrayDataOutput;
import io.trino.connector.CatalogHandle;
import io.trino.metadata.QualifiedObjectName;
import io.trino.security.AccessControl;
import io.trino.security.SecurityContext;
import io.trino.spi.TrinoException;
import io.trino.spi.connector.ColumnSchema;
import io.trino.spi.connector.ManagedStatisticsTarget;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

import java.io.IOException;
import java.nio.file.Files;
import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static com.google.common.base.Preconditions.checkArgument;
import static com.google.common.collect.ImmutableList.toImmutableList;
import static com.google.common.collect.ImmutableMap.toImmutableMap;
import static com.google.common.collect.ImmutableSet.toImmutableSet;
import static com.google.common.io.ByteStreams.newDataOutput;
import static java.nio.charset.StandardCharsets.UTF_8;
import static java.util.Objects.requireNonNull;
import static tools.jackson.core.StreamReadFeature.STRICT_DUPLICATE_DETECTION;
import static tools.jackson.databind.DeserializationFeature.FAIL_ON_MISSING_CREATOR_PROPERTIES;
import static tools.jackson.databind.DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES;
import static tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS;
import static tools.jackson.databind.DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES;
import static tools.jackson.databind.MapperFeature.ALLOW_COERCION_OF_SCALARS;

/**
 * One immutable administrator-issued mapping for a frozen data set.
 */
public final class ManagedStatisticsScope
{
    private static final JsonMapper MAPPER = JsonMapper.builder()
            .enable(STRICT_DUPLICATE_DETECTION)
            .enable(FAIL_ON_MISSING_CREATOR_PROPERTIES, FAIL_ON_NULL_FOR_PRIMITIVES, FAIL_ON_TRAILING_TOKENS, FAIL_ON_UNKNOWN_PROPERTIES)
            .disable(ALLOW_COERCION_OF_SCALARS)
            .build();

    private final Clock clock;
    private final Optional<Denial> unavailable;
    private final Map<Subject, Entry> entries;

    private ManagedStatisticsScope(Clock clock, Optional<Denial> unavailable, Map<Subject, Entry> entries)
    {
        this.clock = requireNonNull(clock, "clock is null");
        this.unavailable = unavailable;
        this.entries = entries;
    }

    public static ManagedStatisticsScope load(ManagedStatisticsConfig config, Clock clock)
    {
        if (!config.isEnabled()) {
            return new ManagedStatisticsScope(clock, Optional.of(Denial.DISABLED), Map.of());
        }

        // Never retain a partially parsed file or silently select one of two conflicting rows.
        try {
            if (config.getScopeFile() != null) {
                Manifest manifest = MAPPER.readValue(Files.readAllBytes(config.getScopeFile().toPath()), Manifest.class);
                if (manifest != null && manifest.clusterId().equals(config.getClusterId())) {
                    Map<Subject, Entry> entries = manifest.entries().stream()
                            .collect(toImmutableMap(Row::subject, row -> new Entry(manifest.clusterId(), manifest.mappingVersion(), row)));
                    return new ManagedStatisticsScope(clock, Optional.empty(), entries);
                }
            }
        }
        catch (IOException | JacksonException | IllegalArgumentException _) {
            // Do not include administrator identities or policy details in a denial.
        }
        return new ManagedStatisticsScope(clock, Optional.of(Denial.INVALID_MAPPING), Map.of());
    }

    /**
     * The caller supplies independently verified source identity evidence. Neither a client
     * session property nor a value copied from the mapping constitutes such evidence.
     */
    public Resolution resolve(
            AccessControl access,
            SecurityContext context,
            CatalogHandle catalog,
            ManagedStatisticsTarget target,
            Optional<String> verifiedProxy,
            Operation operation)
    {
        requireNonNull(operation, "operation is null");
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        Subject subject = new Subject(context.getIdentity().getUser(), catalog.getId(), target.table().getSchemaName(), target.table().getTableName());
        Entry entry = entries.get(subject);
        if (entry == null) {
            return Denial.MISSING_MAPPING;
        }
        Row row = entry.row();
        if (!row.remoteCatalog().equals(target.remoteCatalog()) || !row.remoteSchema().equals(target.remoteSchema()) || !row.remoteTable().equals(target.remoteTable())) {
            return Denial.OBJECT_MISMATCH;
        }
        if (!row.validAt(clock.instant())) {
            return Denial.STALE;
        }
        if (verifiedProxy.isEmpty() || verifiedProxy.get().isBlank()) {
            return Denial.UNKNOWN_PROXY;
        }
        if (!verifiedProxy.get().equals(row.proxyScope())) {
            return Denial.PROXY_MISMATCH;
        }
        if (operation == Operation.MAINTAIN && !row.maintenance()) {
            return Denial.MAINTENANCE_DENIED;
        }

        // Check every original column, including those omitted by projection. A shared
        // scope identifier cannot override a narrower effective policy.
        QualifiedObjectName name = new QualifiedObjectName(catalog.getCatalogName().toString(), subject.schema(), subject.table());
        List<ColumnSchema> columns = target.columns().stream()
                .map(column -> ColumnSchema.builder().setName(column.name()).setType(column.type()).build())
                .collect(toImmutableList());
        try {
            access.checkCanSelectFromColumns(context, name, Optional.empty(), columns.stream().map(ColumnSchema::getName).collect(toImmutableSet()));
            if (operation == Operation.MAINTAIN) {
                access.checkCanInsertIntoTable(context, name, Optional.empty());
            }
            if (!access.getRowFilters(context, name).isEmpty()) {
                return Denial.ROW_FILTER;
            }
            if (!access.getColumnMasks(context, name, columns).isEmpty()) {
                return Denial.COLUMN_MASK;
            }
        }
        catch (TrinoException _) {
            return Denial.ACCESS_DENIED;
        }
        return new Scope(target, entry);
    }

    /**
     * Issue the same key for publication, lookup and query-local caching. A scope is
     * valid only for the target checked by resolve and the mapping that issued it.
     */
    public KeyResult keyFor(ManagedStatisticsTarget target, Scope scope)
    {
        if (scope.target != target) {
            return Denial.OBJECT_MISMATCH;
        }
        Entry entry = scope.entry;
        Row row = entry.row();
        if (entries.get(row.subject()) != entry || !row.validAt(clock.instant())) {
            return Denial.STALE;
        }

        // Fingerprint the original ordered schema. Handles change across queries and
        // can be absent after projection, so they never contribute to persistent identity.
        ByteArrayDataOutput schema = newDataOutput();
        for (ManagedStatisticsTarget.ColumnBinding column : target.columns()) {
            writeText(schema, column.name());
            writeText(schema, column.type().getTypeId().getId());
        }

        ByteArrayDataOutput key = newDataOutput();
        key.writeByte(1); // Encoding version
        writeText(key, entry.clusterId());
        writeText(key, row.tenantId());
        writeText(key, row.accessScopeId());
        writeText(key, entry.mappingVersion());
        writeText(key, row.rowPolicyVersion());
        writeText(key, row.columnMaskVersion());
        writeText(key, row.proxyScope());
        writeText(key, row.subject().catalogId());
        writeOptionalText(key, target.remoteCatalog());
        writeOptionalText(key, target.remoteSchema());
        writeText(key, target.remoteTable());
        writeText(key, row.dataEpoch());
        writeText(key, "FULL_TABLE");
        byte[] fingerprint = Hashing.sha256().hashBytes(schema.toByteArray()).asBytes();
        key.writeByte(2);
        key.writeInt(fingerprint.length);
        key.write(fingerprint);
        return new ScopeKey(key.toByteArray());
    }

    // Fields are tagged (absent, UTF-8, binary) and lengths count bytes, not characters.
    private static void writeOptionalText(ByteArrayDataOutput output, Optional<String> value)
    {
        if (value.isEmpty()) {
            output.writeByte(0);
            return;
        }
        writeText(output, value.get());
    }

    private static void writeText(ByteArrayDataOutput output, String value)
    {
        byte[] bytes = value.getBytes(UTF_8);
        output.writeByte(1);
        output.writeInt(bytes.length);
        output.write(bytes);
    }

    public sealed interface KeyResult
            permits Denial, ScopeKey {}

    public static final class ScopeKey
            implements KeyResult
    {
        private final byte[] encoded;

        private ScopeKey(byte[] encoded)
        {
            this.encoded = encoded;
        }

        public byte[] encoded()
        {
            return encoded.clone();
        }

        @Override
        public boolean equals(Object other)
        {
            return other instanceof ScopeKey that && Arrays.equals(encoded, that.encoded);
        }

        @Override
        public int hashCode()
        {
            return Arrays.hashCode(encoded);
        }
    }

    public enum Operation
    {
        READ,
        MAINTAIN,
    }

    public sealed interface Resolution
            permits Denial, Scope {}

    public enum Denial
            implements Resolution, KeyResult
    {
        DISABLED,
        INVALID_MAPPING,
        MISSING_MAPPING,
        OBJECT_MISMATCH,
        STALE,
        UNKNOWN_PROXY,
        PROXY_MISMATCH,
        MAINTENANCE_DENIED,
        ACCESS_DENIED,
        ROW_FILTER,
        COLUMN_MASK,
    }

    public static final class Scope
            implements Resolution
    {
        private final ManagedStatisticsTarget target;
        private final Entry entry;

        private Scope(ManagedStatisticsTarget target, Entry entry)
        {
            this.target = target;
            this.entry = entry;
        }
    }

    private record Entry(String clusterId, String mappingVersion, Row row) {}

    private record Manifest(String clusterId, String mappingVersion, List<Row> entries)
    {
        private Manifest
        {
            checkArgument(!clusterId.isBlank() && !mappingVersion.isBlank(), "Missing mapping identity");
            entries = List.copyOf(entries);
        }
    }

    private record Subject(String user, String catalogId, String schema, String table)
    {
        private Subject
        {
            checkArgument(!user.isBlank() && !catalogId.isBlank() && !schema.isBlank() && !table.isBlank(), "Incomplete subject");
        }
    }

    private record Row(
            Subject subject,
            Optional<String> remoteCatalog,
            Optional<String> remoteSchema,
            String remoteTable,
            String tenantId,
            String rowPolicyVersion,
            String columnMaskVersion,
            String proxyScope,
            String accessScopeId,
            boolean maintenance,
            Instant validFrom,
            Instant validUntil,
            String dataEpoch)
    {
        private Row
        {
            requireNonNull(subject, "subject is null");
            checkArgument(!remoteTable.isBlank() && !tenantId.isBlank() && !rowPolicyVersion.isBlank() && !columnMaskVersion.isBlank() &&
                    !proxyScope.isBlank() && !accessScopeId.isBlank() && !dataEpoch.isBlank(), "Incomplete mapping");
            checkArgument(validFrom.isBefore(validUntil), "Invalid validity interval");
        }

        public boolean validAt(Instant now)
        {
            return !now.isBefore(validFrom) && now.isBefore(validUntil);
        }
    }
}

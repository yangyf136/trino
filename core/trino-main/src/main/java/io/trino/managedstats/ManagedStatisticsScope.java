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
import io.trino.Session;
import io.trino.connector.CatalogHandle;
import io.trino.metadata.QualifiedObjectName;
import io.trino.security.AccessControl;
import io.trino.security.SecurityContext;
import io.trino.spi.TrinoException;
import io.trino.spi.connector.ColumnSchema;
import io.trino.spi.connector.ManagedStatisticsBinding;
import io.trino.spi.connector.ManagedStatisticsBinding.Source;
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
import java.util.UUID;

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

    // Only a direct server-authenticated session and a verified connector binding
    // may enter the authorization path. The administrator file only restricts access.
    public Resolution resolve(
            AccessControl access,
            Session session,
            CatalogHandle catalog,
            Optional<ManagedStatisticsBinding> binding,
            Operation operation)
    {
        requireNonNull(operation, "operation is null");
        if (unavailable.isPresent()) {
            return unavailable.get();
        }
        if (!session.isDirectlyAuthenticated()) {
            return Denial.UNVERIFIED_IDENTITY;
        }
        if (binding.isEmpty()) {
            return Denial.UNVERIFIED_SOURCE;
        }
        SecurityContext context = SecurityContext.of(session);
        ManagedStatisticsBinding verified = binding.orElseThrow();
        ManagedStatisticsTarget target = verified.target();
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
        if (!verified.source().equals(row.source())) {
            return Denial.SOURCE_MISMATCH;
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
        return new Scope(verified, entry);
    }

    /**
     * M20 supplies a live registration for the authorized object. No version is inferred
     * from an administrator data epoch, a schema fingerprint or a previous key. The store
     * must still check for concurrent invalidation when reading or publishing.
     */
    public KeyResult keyFor(Scope scope, ObjectVersion version)
    {
        if (!scope.object().equals(version.object())) {
            return Denial.OBJECT_MISMATCH;
        }
        ManagedStatisticsTarget target = scope.binding.target();
        Source source = scope.binding.source();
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
        key.writeByte(2); // Never alias unverified v1 records.
        writeText(key, entry.clusterId());
        writeText(key, row.tenantId());
        writeText(key, row.accessScopeId());
        writeText(key, entry.mappingVersion());
        writeText(key, row.rowPolicyVersion());
        writeText(key, row.columnMaskVersion());
        writeText(key, row.identityMode());
        writeText(key, source.account());
        writeText(key, source.roles());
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
        writeText(key, source.version());
        writeUuid(key, source.instanceId());
        writeUuid(key, version.objectId());
        key.writeByte(4);
        key.writeInt(Long.BYTES);
        key.writeLong(version.objectEpoch());
        return new ScopeKey(key.toByteArray(), version, scope.alias(), row.dataEpoch());
    }

    private static void writeUuid(ByteArrayDataOutput output, UUID value)
    {
        output.writeByte(3);
        output.writeInt(2 * Long.BYTES);
        output.writeLong(value.getMostSignificantBits());
        output.writeLong(value.getLeastSignificantBits());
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

        // Typed copies from the same authorized input let storage verify the control row
        // without parsing K or retaining the session, scan handle or mapping.
        private final ObjectVersion version;
        private final ObjectAlias alias;
        private final String dataEpoch;

        private ScopeKey(byte[] encoded, ObjectVersion version, ObjectAlias alias, String dataEpoch)
        {
            this.encoded = encoded;
            this.version = version;
            this.alias = alias;
            this.dataEpoch = dataEpoch;
        }

        ObjectVersion version()
        {
            return version;
        }

        ObjectAlias alias()
        {
            return alias;
        }

        String dataEpoch()
        {
            return dataEpoch;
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
        UNVERIFIED_IDENTITY,
        UNVERIFIED_SOURCE,
        SOURCE_MISMATCH,
        MAINTENANCE_DENIED,
        ACCESS_DENIED,
        ROW_FILTER,
        COLUMN_MASK,
    }

    public static final class Scope
            implements Resolution
    {
        private final ManagedStatisticsBinding binding;
        private final Entry entry;

        private Scope(ManagedStatisticsBinding binding, Entry entry)
        {
            this.binding = binding;
            this.entry = entry;
        }

        public ManagedStatisticsBinding binding()
        {
            return binding;
        }

        ObjectAlias alias()
        {
            Subject subject = entry.row().subject();
            return new ObjectAlias(CatalogHandle.fromId(subject.catalogId()).getCatalogName().toString(), subject.catalogId(), subject.schema(), subject.table());
        }

        String dataEpoch()
        {
            return entry.row().dataEpoch();
        }

        // All aliases and permission keys for a physical table share one invalidation domain.
        public SourceObject object()
        {
            ManagedStatisticsTarget target = binding.target();
            Source source = binding.source();
            return new SourceObject(entry.clusterId(), source.version(), source.instanceId(), target.remoteCatalog(), target.remoteSchema(), target.remoteTable());
        }
    }

    record ObjectAlias(String catalog, String catalogId, String schema, String table) {}

    public record SourceObject(String clusterId, String sourceBindingVersion, UUID instanceId, Optional<String> remoteCatalog, Optional<String> remoteSchema, String remoteTable)
    {
        public SourceObject
        {
            checkArgument(!clusterId.isBlank() && !sourceBindingVersion.isBlank() && !remoteTable.isBlank(), "Incomplete object");
            requireNonNull(instanceId, "instanceId is null");
            requireNonNull(remoteCatalog, "remoteCatalog is null");
            requireNonNull(remoteSchema, "remoteSchema is null");
        }
    }

    public record ObjectVersion(SourceObject object, UUID objectId, long objectEpoch)
    {
        public ObjectVersion
        {
            requireNonNull(object, "object is null");
            checkArgument(!objectId.equals(new UUID(0, 0)), "Missing object identifier");
            checkArgument(objectEpoch > 0, "Invalid object epoch");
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
            String identityMode,
            Source source,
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
                    "FIXED".equals(identityMode) && source != null && !accessScopeId.isBlank() && !dataEpoch.isBlank(), "Incomplete mapping");
            checkArgument(validFrom.isBefore(validUntil), "Invalid validity interval");
        }

        public boolean validAt(Instant now)
        {
            return !now.isBefore(validFrom) && now.isBefore(validUntil);
        }
    }
}

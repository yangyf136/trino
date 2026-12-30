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
import io.airlift.configuration.secrets.SecretsResolver;
import io.opentelemetry.api.OpenTelemetry;
import io.trino.Session;
import io.trino.connector.CatalogHandle;
import io.trino.managedstats.ManagedStatisticsScope.Denial;
import io.trino.managedstats.ManagedStatisticsScope.ObjectVersion;
import io.trino.managedstats.ManagedStatisticsScope.Operation;
import io.trino.managedstats.ManagedStatisticsScope.Resolution;
import io.trino.managedstats.ManagedStatisticsScope.Scope;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;
import io.trino.plugin.base.security.DefaultSystemAccessControl;
import io.trino.plugin.base.security.FileBasedSystemAccessControl;
import io.trino.security.AccessControlConfig;
import io.trino.security.AccessControlManager;
import io.trino.spi.NodeVersion;
import io.trino.spi.QueryId;
import io.trino.spi.connector.ColumnHandle;
import io.trino.spi.connector.ConnectorTableHandle;
import io.trino.spi.connector.ManagedStatisticsBinding;
import io.trino.spi.connector.ManagedStatisticsBinding.Source;
import io.trino.spi.connector.ManagedStatisticsTarget;
import io.trino.spi.connector.ManagedStatisticsTarget.ColumnBinding;
import io.trino.spi.connector.SchemaTableName;
import io.trino.spi.security.Identity;
import io.trino.transaction.TransactionId;
import io.trino.transaction.TransactionManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static io.airlift.concurrent.MoreFutures.getFutureValue;
import static io.trino.managedstats.ManagedStatisticsScope.Operation.MAINTAIN;
import static io.trino.managedstats.ManagedStatisticsScope.Operation.READ;
import static io.trino.server.security.TestingVerifiedAuthentication.verifiedAuthentication;
import static io.trino.spi.type.BigintType.BIGINT;
import static io.trino.spi.type.IntegerType.INTEGER;
import static io.trino.testing.TestingEventListenerManager.emptyEventListenerManager;
import static io.trino.testing.TestingSession.testSessionBuilder;
import static io.trino.transaction.InMemoryTransactionManager.createTestTransactionManager;
import static java.time.ZoneOffset.UTC;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

public class TestManagedStatisticsScope
{
    private static final Instant START = Instant.parse("2026-12-13T00:00:00Z");
    private static final CatalogHandle CATALOG = CatalogHandle.fromId("mysql:normal:v1");
    private static final Source SOURCE = new Source("source-1", new UUID(0, 1), "mysql-reader@%", "NONE");
    private static final UUID OBJECT_ID = new UUID(0, 2);
    private static final ManagedStatisticsTarget TARGET = new ManagedStatisticsTarget(
            new SchemaTableName("tpch", "item"),
            Optional.of("tpch"),
            Optional.empty(),
            "item",
            List.of(new ColumnBinding("i_item_sk", BIGINT, Optional.empty()), new ColumnBinding("i_manager_id", BIGINT, Optional.empty())));

    @TempDir
    Path directory;
    private final TransactionManager transactions = createTestTransactionManager();
    private TransactionId transaction;
    private AccessControlManager access;

    @BeforeEach
    void setUp()
            throws IOException
    {
        // These rules are evaluated by Trino independently of the administrator's mapping.
        Path rules = Files.writeString(directory.resolve("access.json"),
                """
                {"tables":[
                  {"user":"W", "privileges":["SELECT","INSERT"]},
                  {"user":"R|X", "privileges":["SELECT"]},
                  {"user":"filtered", "privileges":["SELECT"], "filter":"i_item_sk > 1"},
                  {"user":"masked", "privileges":["SELECT"], "columns":[{"name":"i_manager_id","mask":"0"}]},
                  {"user":"partial", "privileges":["SELECT"], "columns":[{"name":"i_manager_id","allow":false}]}
                ]}
                """);
        access = new AccessControlManager(
                NodeVersion.UNKNOWN,
                transactions,
                emptyEventListenerManager(),
                new AccessControlConfig(),
                OpenTelemetry.noop(),
                new SecretsResolver(Map.of()),
                DefaultSystemAccessControl.NAME);
        access.loadSystemAccessControl(FileBasedSystemAccessControl.NAME, Map.of("security.config-file", rules.toString()));
        transaction = transactions.beginTransaction(true);
    }

    @AfterEach
    void tearDown()
    {
        getFutureValue(transactions.asyncAbort(transaction));
        access.destroy();
    }

    @Test
    void testEquivalentReaders()
            throws IOException
    {
        ManagedStatisticsScope mapping = load(manifest(entry("W"), entry("R")), START);
        assertThat(resolve(mapping, "W", MAINTAIN)).isInstanceOf(Scope.class);
        assertThat(resolve(mapping, "R", READ)).isInstanceOf(Scope.class);
        assertThat(resolve(mapping, "R", MAINTAIN)).isEqualTo(Denial.MAINTENANCE_DENIED);
        assertThat(resolve(mapping, "X", READ)).isEqualTo(Denial.MISSING_MAPPING);
        assertThat(mapping.resolve(access, context("R"), CATALOG, Optional.empty(), READ)).isEqualTo(Denial.UNVERIFIED_SOURCE);
        assertThat(mapping.resolve(access, context("R"), CATALOG, binding(TARGET, new Source("other", SOURCE.instanceId(), SOURCE.account(), SOURCE.roles())), READ)).isEqualTo(Denial.SOURCE_MISMATCH);
    }

    @Test
    void testMappingCannotGrantAccess()
            throws IOException
    {
        ManagedStatisticsScope mapping = load(manifest(entry("R").replace("false", "true"), entry("masked"), entry("filtered"), entry("partial")), START);
        assertThat(resolve(mapping, "R", MAINTAIN)).isEqualTo(Denial.ACCESS_DENIED);
        // The masked column is not projected. Full-table visibility is still required.
        assertThat(resolve(mapping, "masked", READ)).isEqualTo(Denial.COLUMN_MASK);
        assertThat(resolve(mapping, "filtered", READ)).isEqualTo(Denial.ROW_FILTER);
        assertThat(resolve(mapping, "partial", READ)).isEqualTo(Denial.ACCESS_DENIED);
    }

    @Test
    void testStaleMapping()
            throws IOException
    {
        String json = manifest(entry("R"));
        assertThat(resolve(load(json, START.minusNanos(1)), "R", READ)).isEqualTo(Denial.STALE);
        assertThat(resolve(load(json, START.plusSeconds(3600).minusNanos(1)), "R", READ)).isInstanceOf(Scope.class);
        assertThat(resolve(load(json, START.plusSeconds(3600)), "R", READ)).isEqualTo(Denial.STALE);
        assertThat(resolve(load(json.replace("cluster-1", "cluster-2"), START), "R", READ)).isEqualTo(Denial.INVALID_MAPPING);
        assertThat(resolve(load(json.replace("v1", "v2"), START), "R", READ)).isEqualTo(Denial.MISSING_MAPPING);
        assertThat(resolve(load(json.replace("\"remoteTable\":\"item\"", "\"remoteTable\":\"other\""), START), "R", READ)).isEqualTo(Denial.OBJECT_MISMATCH);
    }

    @Test
    void testInvalidManifest()
            throws IOException
    {
        String row = entry("R");
        for (String json : List.of(
                manifest(row.replace("FIXED", "PROXY")),
                manifest(row.replace("source-1", "")),
                manifest(row.replace("mysql-reader@%", "")),
                manifest(row.replace("NONE", "")),
                manifest(row.replace("00000000-0000-0000-0000-000000000001", "invalid")),
                manifest(row, row.replace("tenant-1", "tenant-2")),
                manifest(row.replace("\"maintenance\":false,", "")),
                manifest(row.replace("tenant-1", "")),
                manifest(row.replace("01:00:00", "00:00:00")),
                manifest(row.replace("\"user\":", "\"user\":\"W\",\"user\":")),
                manifest(row.replace("\"remoteSchema\":null,", "")),
                manifest(row) + "{}")) {
            assertThat(resolve(load(json, START), "R", READ)).as(json).isEqualTo(Denial.INVALID_MAPPING);
        }
        assertThat(resolve(ManagedStatisticsScope.load(new ManagedStatisticsConfig(), Clock.systemUTC()), "R", READ)).isEqualTo(Denial.DISABLED);
    }

    @Test
    void testScopeIsolation()
            throws IOException
    {
        ManagedStatisticsScope mapping = load(manifest(entry("W"), entry("R"), entry("X").replace("tenant-1", "tenant-2")), START);
        ScopeKey writer = key(mapping, "W", TARGET, MAINTAIN);
        // Match the exact bytes that a store would see and independently exercise Java cache equality.
        Map<ByteBuffer, String> published = Map.of(ByteBuffer.wrap(writer.encoded()), "version");
        Map<ScopeKey, String> cached = Map.of(writer, "version");
        for (String user : List.of("R", "X", "R")) {
            ScopeKey reader = key(mapping, user, TARGET, READ);
            assertThat(published.get(ByteBuffer.wrap(reader.encoded()))).isEqualTo(cached.get(reader));
            assertThat(cached.containsKey(reader)).isEqualTo(user.equals("R"));
        }
        byte[] copy = writer.encoded();
        copy[0] = 0;
        assertThat(writer).isEqualTo(key(mapping, "R", TARGET, READ));
        // The original v1 vector remains isolated. This v2 fixture is encoded independently.
        assertThat(writer.encoded()[0]).isEqualTo((byte) 2);
        assertThat(Hashing.sha256().hashBytes(writer.encoded()).toString()).isEqualTo("536e6a92764998e55b88b8ca6d39c53b5f5dd90035c847404abc2c1c2797d960");
        assertThat(Hashing.sha256().hashBytes(writer.encoded()).toString()).isNotEqualTo("fa3a81108467b9103b3d6716b704ad478126eaae118d75b77b49ba05d539fe5d");
    }

    @ParameterizedTest
    @ValueSource(strings = {"tenant-1", "full", "rows-1", "masks-1", "version-1", "load-1"})
    void testKeyDimensions(String field)
            throws IOException
    {
        String json = manifest(entry("R"));
        ScopeKey original = key(load(json, START), "R", TARGET, READ);
        ScopeKey changed = key(load(json.replace(field, field + "-new"), START), "R", TARGET, READ);
        assertThat(changed).isNotEqualTo(original);
        assertThat(changed.encoded()).isNotEqualTo(original.encoded());
    }

    @Test
    void testClusterCatalogAndProxy()
            throws IOException
    {
        String json = manifest(entry("R"));
        ScopeKey original = key(load(json, START), "R", TARGET, READ);
        ManagedStatisticsScope cluster = load(json.replace("cluster-1", "cluster-2"), START, "cluster-2");
        assertThat(key(cluster, "R", TARGET, READ)).isNotEqualTo(original);
        ManagedStatisticsScope catalog = load(json.replace("normal:v1", "normal:v2"), START);
        Scope catalogScope = (Scope) catalog.resolve(access, context("R"), CatalogHandle.fromId("mysql:normal:v2"), binding(TARGET, SOURCE), READ);
        assertThat(catalog.keyFor(catalogScope, version(catalogScope))).isNotEqualTo(original).isInstanceOf(ScopeKey.class);
        ManagedStatisticsScope proxy = load(json.replace("mysql-reader", "mysql-other"), START);
        Scope proxyScope = (Scope) proxy.resolve(access, context("R"), CATALOG, binding(TARGET, new Source("source-1", SOURCE.instanceId(), "mysql-other@%", "NONE")), READ);
        assertThat(proxy.keyFor(proxyScope, version(proxyScope))).isNotEqualTo(original).isInstanceOf(ScopeKey.class);
    }

    @Test
    void testRebuildAndProjection()
            throws IOException
    {
        String json = manifest(entry("R"));
        ManagedStatisticsScope mapping = load(json, START);
        Scope scope = (Scope) resolve(mapping, "R", READ);
        ScopeKey original = (ScopeKey) mapping.keyFor(scope, version(scope));
        ManagedStatisticsTarget projected = targetWithColumns(List.of(
                new ColumnBinding("i_item_sk", BIGINT, Optional.of(new ColumnHandle() {})), TARGET.columns().getLast()));
        assertThat(key(mapping, "R", projected, READ)).isEqualTo(original);
        assertThat(key(mapping, "R", targetWithColumns(TARGET.columns().reversed()), READ)).isNotEqualTo(original);
        ManagedStatisticsTarget changed = targetWithColumns(List.of(TARGET.columns().getFirst(), new ColumnBinding("i_manager_id", INTEGER, Optional.empty())));
        assertThat(key(mapping, "R", changed, READ)).isNotEqualTo(original);
        assertThat(scope.binding().target()).isSameAs(TARGET);
        assertThat(scope.binding().target()).isNotSameAs(changed);

        // A changed external data epoch remains independent of the object control version.
        ManagedStatisticsScope rebuilt = load(json.replace("load-1", "load-2"), START);
        assertThat(rebuilt.keyFor(scope, version(scope))).isEqualTo(Denial.STALE);
        assertThat(key(rebuilt, "R", TARGET, READ)).isNotEqualTo(original);
    }

    @Test
    void testRemoteComponents()
            throws IOException
    {
        String json = manifest(entry("R"));
        ScopeKey original = key(load(json, START), "R", TARGET, READ);
        ManagedStatisticsTarget emptySchema = new ManagedStatisticsTarget(TARGET.table(), TARGET.remoteCatalog(), Optional.of(""), "item", TARGET.columns());
        assertThat(key(load(json.replace("null", "\"\""), START), "R", emptySchema, READ)).isNotEqualTo(original);
        // These names would collide with a dotted or delimiter-free concatenation.
        assertThat(remoteKey("a.b", "c")).isNotEqualTo(remoteKey("a", "b.c"));
        assertThat(remoteKey("ab", "c")).isNotEqualTo(remoteKey("a", "bc"));
    }

    private ScopeKey remoteKey(String catalog, String table)
            throws IOException
    {
        String json = manifest(entry("R")).replace("\"remoteCatalog\":\"tpch\"", "\"remoteCatalog\":\"" + catalog + "\"")
                .replace("\"remoteTable\":\"item\"", "\"remoteTable\":\"" + table + "\"");
        ManagedStatisticsTarget target = new ManagedStatisticsTarget(TARGET.table(), Optional.of(catalog), Optional.empty(), table, TARGET.columns());
        return key(load(json, START), "R", target, READ);
    }

    private static ManagedStatisticsTarget targetWithColumns(List<ColumnBinding> columns)
    {
        return new ManagedStatisticsTarget(TARGET.table(), TARGET.remoteCatalog(), TARGET.remoteSchema(), TARGET.remoteTable(), columns);
    }

    private ScopeKey key(ManagedStatisticsScope mapping, String user, ManagedStatisticsTarget target, Operation operation)
    {
        Scope scope = (Scope) mapping.resolve(access, context(user), CATALOG, binding(target, SOURCE), operation);
        return (ScopeKey) mapping.keyFor(scope, version(scope));
    }

    private Resolution resolve(ManagedStatisticsScope mapping, String user, Operation operation)
    {
        return mapping.resolve(access, context(user), CATALOG, binding(TARGET, SOURCE), operation);
    }

    @Test
    void testSelfAssertion()
            throws IOException
    {
        ManagedStatisticsScope mapping = load(manifest(entry("R")), START);
        Session unverified = testSessionBuilder().setTransactionId(transaction)
                .setIdentity(Identity.ofUser("R")).setOriginalIdentity(Identity.ofUser("R")).build();
        assertThat(mapping.resolve(access, unverified, CATALOG, binding(TARGET, SOURCE), READ)).isEqualTo(Denial.UNVERIFIED_IDENTITY);
        for (Source changed : List.of(
                new Source("source-2", SOURCE.instanceId(), SOURCE.account(), SOURCE.roles()),
                new Source("source-1", new UUID(0, 3), SOURCE.account(), SOURCE.roles()),
                new Source("source-1", SOURCE.instanceId(), "other@%", SOURCE.roles()),
                new Source("source-1", SOURCE.instanceId(), SOURCE.account(), "new-role"))) {
            assertThat(mapping.resolve(access, context("R"), CATALOG, binding(TARGET, changed), READ)).isEqualTo(Denial.SOURCE_MISMATCH);
        }
    }

    @Test
    void testInvalidatedGeneration()
            throws IOException
    {
        String json = manifest(entry("W"), entry("R"), entry("X").replace("tenant-1", "tenant-2"));
        ManagedStatisticsScope mapping = load(json, START);
        Scope writer = (Scope) resolve(mapping, "W", MAINTAIN);
        Scope reader = (Scope) resolve(mapping, "R", READ);
        Scope otherTenant = (Scope) resolve(mapping, "X", READ);
        assertThat(writer.object()).isEqualTo(reader.object()).isEqualTo(otherTenant.object());
        ObjectVersion old = version(writer);
        ObjectVersion next = new ObjectVersion(writer.object(), OBJECT_ID, 2);
        assertThat(mapping.keyFor(writer, old)).isEqualTo(mapping.keyFor(reader, old));
        assertThat(mapping.keyFor(reader, next)).isNotEqualTo(mapping.keyFor(writer, old));
        assertThat(mapping.keyFor(reader, new ObjectVersion(reader.object(), new UUID(0, 3), 1))).isNotEqualTo(mapping.keyFor(reader, old));
        assertThat(digest(mapping.keyFor(reader, next))).isEqualTo("416a7626e6e9971f0bb7f71a6f71f3883c2c574edaa2e15daace9085d676fec2");
        assertThat(digest(mapping.keyFor(otherTenant, old))).isEqualTo("fa1449e78e4982422ce1af9e6b5af216882ce5f9a1f68c4438b5034527d0b4d0");
        ManagedStatisticsScope changed = load(json.replace("source-1", "source-2"), START);
        Source replacement = new Source("source-2", SOURCE.instanceId(), SOURCE.account(), SOURCE.roles());
        Scope rebound = (Scope) changed.resolve(access, context("R"), CATALOG, binding(TARGET, replacement), READ);
        assertThat(changed.keyFor(rebound, old)).isEqualTo(Denial.OBJECT_MISMATCH);
        assertThat(digest(changed.keyFor(rebound, version(rebound)))).isEqualTo("53335f72c1455c40883502d02f944c79facd67e12bc008f4e971fd17819c57a4");
        assertThatThrownBy(() -> new ObjectVersion(reader.object(), OBJECT_ID, 0)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new ObjectVersion(reader.object(), new UUID(0, 0), 1)).isInstanceOf(IllegalArgumentException.class);
    }

    private static String digest(ManagedStatisticsScope.KeyResult result)
    {
        return Hashing.sha256().hashBytes(((ScopeKey) result).encoded()).toString();
    }

    private static ObjectVersion version(Scope scope)
    {
        return new ObjectVersion(scope.object(), OBJECT_ID, 1);
    }

    private static Optional<ManagedStatisticsBinding> binding(ManagedStatisticsTarget target, Source source)
    {
        return Optional.of(new ManagedStatisticsBinding(target, source, new ConnectorTableHandle() {}));
    }

    private Session context(String user)
    {
        return testSessionBuilder()
                .setTransactionId(transaction)
                .setIdentity(Identity.ofUser(user))
                .setOriginalIdentity(Identity.ofUser(user))
                .setDirectAuthentication(verifiedAuthentication(user))
                .setQueryId(new QueryId("query_id"))
                .setStart(START)
                .build();
    }

    private ManagedStatisticsScope load(String json, Instant now)
            throws IOException
    {
        return load(json, now, "cluster-1");
    }

    private ManagedStatisticsScope load(String json, Instant now, String clusterId)
            throws IOException
    {
        Path file = Files.writeString(directory.resolve("scope.json"), json);
        ManagedStatisticsConfig config = new ManagedStatisticsConfig().setEnabled(true).setClusterId(clusterId).setScopeFile(file.toFile());
        return ManagedStatisticsScope.load(config, Clock.fixed(now, UTC));
    }

    private static String manifest(String... entries)
    {
        return """
               {"clusterId":"cluster-1","mappingVersion":"version-1","entries":[%s]}
               """.formatted(String.join(",", entries));
    }

    private static String entry(String user)
    {
        return """
               {"subject":{"user":"%s","catalogId":"mysql:normal:v1","schema":"tpch","table":"item"},
                "remoteCatalog":"tpch","remoteSchema":null,"remoteTable":"item",
                "tenantId":"tenant-1","rowPolicyVersion":"rows-1","columnMaskVersion":"masks-1",
                "identityMode":"FIXED","source":{"version":"source-1","instanceId":"00000000-0000-0000-0000-000000000001","account":"mysql-reader@%%","roles":"NONE"},"accessScopeId":"full","maintenance":%s,
                "validFrom":"2026-12-13T00:00:00Z","validUntil":"2026-12-13T01:00:00Z","dataEpoch":"load-1"}
               """.formatted(user, user.equals("W"));
    }
}

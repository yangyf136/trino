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

import com.google.common.collect.ImmutableMap;
import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;

import java.nio.ByteBuffer;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Properties;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static java.lang.Math.toIntExact;
import static java.lang.System.nanoTime;
import static java.sql.Connection.TRANSACTION_READ_COMMITTED;
import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.MICROS;
import static java.util.Collections.nCopies;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

/**
 * Coordinator-side storage for authorized, full-table scope keys. The schema is provisioned
 * separately. No connection or transaction is held while statistics are being collected.
 */
public final class PostgresManagedStatisticsStore
{
    static final Duration READ_TIMEOUT = Duration.ofSeconds(1);
    static final Duration WRITE_TIMEOUT = Duration.ofSeconds(5);
    private static final String UPSERT =
            """
            INSERT INTO managed_stats.current_table_stats AS current_stats
                (scope_key, generation, batch_id, collected_at, row_count)
            VALUES (?, ?, ?, ?, ?)
            ON CONFLICT (scope_key) DO UPDATE SET
                generation = EXCLUDED.generation,
                batch_id = EXCLUDED.batch_id,
                collected_at = EXCLUDED.collected_at,
                published_at = EXCLUDED.published_at,
                row_count = EXCLUDED.row_count
            WHERE current_stats.generation < EXCLUDED.generation
            """;

    private final ConnectionFactory connections;

    public PostgresManagedStatisticsStore(String jdbcUrl, String user, String password)
    {
        this(timeoutMillis -> {
            Properties properties = new Properties();
            properties.setProperty("user", user);
            properties.setProperty("password", password);
            // pgJDBC accepts fractional seconds. Never change the process-wide DriverManager timeout.
            properties.setProperty("loginTimeout", Double.toString(timeoutMillis / 1000.0));
            // Cancel lock waits on the server before the socket deadline. Leave the final tenth
            // for network transit, reporting the failure and releasing transaction resources.
            properties.setProperty("options", "-c statement_timeout=" + Math.max(1, timeoutMillis * 9 / 10));
            return DriverManager.getConnection(jdbcUrl, properties);
        });
    }

    PostgresManagedStatisticsStore(ConnectionFactory connections)
    {
        this.connections = requireNonNull(connections, "connections is null");
    }

    public ManagedStatisticsObjectManager objects()
    {
        return new PostgresManagedStatisticsObjectStore(connections);
    }

    /**
     * Reserve once per logical request, before starting collection. Every retry keeps this batch,
     * including its original generation. Gaps in the sequence are intentional.
     */
    public Batch reserveBatch(ScopeKey key)
            throws SQLException
    {
        requireNonNull(key, "key is null");
        Deadline deadline = Deadline.after(WRITE_TIMEOUT);
        try (Connection connection = connections.open(deadline.remainingMillis());
                PreparedStatement statement = connection.prepareStatement("SELECT nextval('managed_stats.collection_generation')")) {
            deadline.applyTo(connection);
            try (ResultSet result = statement.executeQuery()) {
                if (!result.next()) {
                    throw new SQLException("Missing statistics generation");
                }
                long generation = result.getLong(1);
                deadline.remainingMillis();
                return new Batch(key, generation, generation + ":" + UUID.randomUUID());
            }
        }
    }

    public PublishResult publish(Measurement measurement)
            throws SQLException
    {
        requireNonNull(measurement, "measurement is null");
        Deadline deadline = Deadline.after(WRITE_TIMEOUT);
        boolean commitAttempted = false;
        try (Connection connection = connections.open(deadline.remainingMillis())) {
            deadline.applyTo(connection);
            connection.setTransactionIsolation(TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            try {
                if (!write(connection, measurement, deadline)) {
                    // ON CONFLICT locked the row, including when its WHERE condition was false.
                    // Classify while that lock is held, then release it without updating published_at.
                    Optional<Measurement> current = current(connection, measurement.batch().key(), deadline);
                    PublishResult result = classify(measurement, current, PublishResult.DUPLICATE);
                    deadline.applyTo(connection);
                    connection.rollback();
                    return result;
                }
                deadline.applyTo(connection);
            }
            catch (SQLException | RuntimeException failure) {
                try {
                    deadline.applyTo(connection);
                    connection.rollback();
                }
                catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }

            commitAttempted = true;
            connection.commit();
            return PublishResult.PUBLISHED;
        }
        catch (SQLException failure) {
            if (!commitAttempted) {
                throw failure;
            }
            // The original connection has been closed. Committing may have succeeded even if
            // its response was lost. Never allocate a replacement generation or retry the write.
            return confirmBatch(measurement, deadline);
        }
    }

    /**
     * Explicit, read-only reconciliation of a previously unresolved batch.
     */
    public PublishResult confirmBatch(Measurement measurement)
            throws SQLException
    {
        return confirmBatch(measurement, Deadline.after(READ_TIMEOUT));
    }

    private PublishResult confirmBatch(Measurement measurement, Deadline deadline)
            throws SQLException
    {
        Optional<Measurement> current;
        try (Connection connection = connections.open(deadline.remainingMillis())) {
            current = current(connection, measurement.batch().key(), deadline);
        }
        catch (SQLException unavailable) {
            return PublishResult.UNKNOWN;
        }
        return classify(measurement, current, PublishResult.PUBLISHED);
    }

    private static PublishResult classify(Measurement attempted, Optional<Measurement> current, PublishResult match)
            throws SQLException
    {
        // An older row or a miss cannot disprove an in-flight commit. A newer row says
        // nothing about whether this batch was once current, only that it must not be replayed.
        if (current.isEmpty() || current.get().batch().generation() < attempted.batch().generation()) {
            return PublishResult.UNKNOWN;
        }
        if (current.get().batch().generation() > attempted.batch().generation()) {
            return PublishResult.SUPERSEDED;
        }
        if (!current.get().equals(attempted)) {
            throw new SQLException("Conflicting statistics for the same generation");
        }
        return match;
    }

    private static Optional<Measurement> current(Connection connection, ScopeKey key, Deadline deadline)
            throws SQLException
    {
        Map<ScopeKey, Snapshot> snapshots = read(connection, Map.of(ByteBuffer.wrap(key.encoded()), key), deadline);
        return Optional.ofNullable(snapshots.get(key)).map(Snapshot::measurement);
    }

    public Map<ScopeKey, Snapshot> readPublished(Collection<ScopeKey> keys)
            throws SQLException
    {
        return readPublished(keys, READ_TIMEOUT);
    }

    /**
     * One statement sees a consistent set of complete rows. The caller must authorize the keys
     * first. A smaller remaining caller budget may shorten, but never extend, the read timeout.
     */
    public Map<ScopeKey, Snapshot> readPublished(Collection<ScopeKey> keys, Duration remaining)
            throws SQLException
    {
        if (keys.isEmpty()) {
            return ImmutableMap.of();
        }
        if (!remaining.isPositive()) {
            throw new SQLTimeoutException("Managed statistics read budget exhausted");
        }
        Deadline deadline = Deadline.after(remaining.compareTo(READ_TIMEOUT) < 0 ? remaining : READ_TIMEOUT);
        // ByteBuffer compares the full encoding by content. Only return the caller's actual keys,
        // never a key inferred from a table name or an untrusted database row.
        Map<ByteBuffer, ScopeKey> requested = new LinkedHashMap<>();
        for (ScopeKey key : keys) {
            deadline.remainingMillis();
            requested.putIfAbsent(ByteBuffer.wrap(key.encoded()), key);
        }
        try (Connection connection = connections.open(deadline.remainingMillis())) {
            return read(connection, requested, deadline);
        }
    }

    private static Map<ScopeKey, Snapshot> read(Connection connection, Map<ByteBuffer, ScopeKey> requested, Deadline deadline)
            throws SQLException
    {
        String sql =
                """
                SELECT scope_key, generation, batch_id, collected_at, published_at, row_count
                FROM managed_stats.current_table_stats WHERE scope_key IN (%s)
                """.formatted(String.join(", ", nCopies(requested.size(), "?")));
        ImmutableMap.Builder<ScopeKey, Snapshot> snapshots = ImmutableMap.builder();
        try (PreparedStatement statement = connection.prepareStatement(sql)) {
            int index = 1;
            for (ByteBuffer key : requested.keySet()) {
                statement.setBytes(index++, key.array());
            }
            deadline.applyTo(connection);
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    deadline.remainingMillis();
                    ScopeKey key = requested.get(ByteBuffer.wrap(result.getBytes("scope_key")));
                    if (key != null) {
                        decode(key, result).ifPresent(snapshot -> snapshots.put(key, snapshot));
                    }
                }
            }
        }
        deadline.remainingMillis();
        return snapshots.buildOrThrow();
    }

    private static Optional<Snapshot> decode(ScopeKey key, ResultSet result)
            throws SQLException
    {
        // A malformed row must neither look like a measured zero nor suppress other valid scopes.
        Long generation = result.getObject("generation", Long.class);
        String id = result.getString("batch_id");
        Long rows = result.getObject("row_count", Long.class);
        OffsetDateTime collected = result.getObject("collected_at", OffsetDateTime.class);
        OffsetDateTime published = result.getObject("published_at", OffsetDateTime.class);
        if (generation == null || id == null || rows == null || collected == null || published == null) {
            return Optional.empty();
        }
        try {
            Batch batch = new Batch(key, generation, id);
            return Optional.of(new Snapshot(new Measurement(batch, collected.toInstant(), rows), published.toInstant()));
        }
        catch (IllegalArgumentException invalid) {
            return Optional.empty();
        }
    }

    private static boolean write(Connection connection, Measurement measurement, Deadline deadline)
            throws SQLException
    {
        // Compare generations in the same statement that writes the entire row. A pre-read
        // would allow concurrent collectors to make a decision based on an obsolete version.
        Batch batch = measurement.batch();
        try (PreparedStatement statement = connection.prepareStatement(UPSERT)) {
            statement.setBytes(1, batch.key().encoded());
            statement.setLong(2, batch.generation());
            statement.setString(3, batch.id());
            statement.setObject(4, measurement.collectedAt().atOffset(UTC));
            statement.setLong(5, measurement.rowCount());
            deadline.applyTo(connection);
            return statement.executeUpdate() == 1;
        }
    }

    public record Batch(ScopeKey key, long generation, String id)
    {
        public Batch
        {
            requireNonNull(key, "key is null");
            requireNonNull(id, "id is null");
            checkArgument(generation > 0, "generation must be positive");
            String prefix = generation + ":";
            checkArgument(id.startsWith(prefix), "Invalid statistics batch generation");

            // UUID.fromString also accepts abbreviated groups. Require the full 8-4-4-4-12
            // representation and the version and variant produced by UUID.randomUUID().
            String suffix = id.substring(prefix.length());
            UUID uuid = UUID.fromString(suffix);
            checkArgument(uuid.version() == 4 && uuid.variant() == 2 && uuid.toString().equalsIgnoreCase(suffix), "Invalid statistics batch UUID");
        }
    }

    public record Measurement(Batch batch, Instant collectedAt, long rowCount)
    {
        public Measurement
        {
            requireNonNull(batch, "batch is null");
            requireNonNull(collectedAt, "collectedAt is null");
            checkArgument(rowCount >= 0, "rowCount is negative");
            // Persist and compare at PostgreSQL timestamp precision, including on a callback replay.
            collectedAt = collectedAt.truncatedTo(MICROS);
        }
    }

    public record Snapshot(Measurement measurement, Instant publishedAt)
    {
        public Snapshot
        {
            requireNonNull(measurement, "measurement is null");
            requireNonNull(publishedAt, "publishedAt is null");
        }
    }

    public enum PublishResult
    {
        PUBLISHED,
        DUPLICATE,
        SUPERSEDED,
        UNKNOWN,
    }

    @FunctionalInterface
    interface ConnectionFactory
    {
        Connection open(int timeoutMillis)
                throws SQLException;
    }

    // All blocking phases share one monotonic budget. A zero JDBC timeout would mean unlimited time.
    record Deadline(long endNanos)
    {
        public static Deadline after(Duration timeout)
        {
            return new Deadline(nanoTime() + timeout.toNanos());
        }

        public int remainingMillis()
                throws SQLTimeoutException
        {
            long remaining = NANOSECONDS.toMillis(endNanos - nanoTime());
            if (remaining <= 0) {
                throw new SQLTimeoutException("Managed statistics operation timed out");
            }
            return toIntExact(remaining);
        }

        public void applyTo(Connection connection)
                throws SQLException
        {
            int remaining = remainingMillis();
            // A socket timeout also needs time to propagate through pgJDBC and close the connection.
            connection.setNetworkTimeout(Runnable::run, remaining - Math.min(25, remaining / 10));
        }
    }
}

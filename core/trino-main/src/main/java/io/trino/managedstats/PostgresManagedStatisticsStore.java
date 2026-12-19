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

import io.trino.managedstats.ManagedStatisticsScope.ScopeKey;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.SQLTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Properties;
import java.util.UUID;

import static com.google.common.base.Preconditions.checkArgument;
import static java.lang.Math.toIntExact;
import static java.lang.System.nanoTime;
import static java.sql.Connection.TRANSACTION_READ_COMMITTED;
import static java.time.ZoneOffset.UTC;
import static java.time.temporal.ChronoUnit.MICROS;
import static java.util.Objects.requireNonNull;
import static java.util.concurrent.TimeUnit.NANOSECONDS;

/**
 * Coordinator-side storage for authorized, full-table scope keys. The schema is provisioned
 * separately. No connection or transaction is held while statistics are being collected.
 */
public final class PostgresManagedStatisticsStore
{
    private static final Duration WRITE_TIMEOUT = Duration.ofSeconds(5);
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
            return DriverManager.getConnection(jdbcUrl, properties);
        });
    }

    PostgresManagedStatisticsStore(ConnectionFactory connections)
    {
        this.connections = requireNonNull(connections, "connections is null");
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
        try (Connection connection = connections.open(deadline.remainingMillis())) {
            deadline.applyTo(connection);
            connection.setTransactionIsolation(TRANSACTION_READ_COMMITTED);
            connection.setAutoCommit(false);
            try {
                if (!write(connection, measurement, deadline)) {
                    throw new SQLException("Statistics generation did not advance");
                }
                deadline.applyTo(connection);
            }
            catch (SQLException | RuntimeException failure) {
                try {
                    connection.rollback();
                }
                catch (SQLException rollbackFailure) {
                    failure.addSuppressed(rollbackFailure);
                }
                throw failure;
            }

            // A commit failure may be a lost acknowledgement. Never report it as a known rollback.
            connection.commit();
            return PublishResult.PUBLISHED;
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
            // Include the reservation in the stable identifier so it cannot be reused with a newer generation.
            checkArgument(id.startsWith(generation + ":") && !id.substring(id.indexOf(':') + 1).isBlank(), "Invalid statistics batch");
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

    public enum PublishResult
    {
        PUBLISHED
    }

    @FunctionalInterface
    interface ConnectionFactory
    {
        Connection open(int timeoutMillis)
                throws SQLException;
    }

    // All blocking phases share one monotonic budget. A zero JDBC timeout would mean unlimited time.
    private record Deadline(long endNanos)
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
            connection.setNetworkTimeout(Runnable::run, remainingMillis());
        }
    }
}

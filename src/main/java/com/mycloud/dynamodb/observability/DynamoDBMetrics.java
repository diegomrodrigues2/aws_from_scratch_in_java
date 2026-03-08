package com.mycloud.dynamodb.observability;

import com.mycloud.observability.MetricsCollector;

import java.util.Objects;

/**
 * Centralises all DynamoDB observability instrumentation.
 *
 * <h2>Four Golden Signals (NF-6.1, NF-6.2, NF-6.3)</h2>
 * <ul>
 *   <li><b>Latency</b>  — {@link #recordOperationLatency}</li>
 *   <li><b>Traffic</b>  — {@link #recordRequest} / {@link #recordThrottledRequest}</li>
 *   <li><b>Errors</b>   — {@link #recordError}</li>
 *   <li><b>Saturation</b> — {@link #recordTokenBucketSaturation}</li>
 * </ul>
 *
 * <h2>Per-table metrics (NF-6.2)</h2>
 * <ul>
 *   <li>ConsumedReadCapacityUnits</li>
 *   <li>ConsumedWriteCapacityUnits</li>
 *   <li>ThrottledRequests</li>
 *   <li>SuccessfulRequestLatency</li>
 * </ul>
 *
 * <h2>Per-partition metrics (NF-6.3)</h2>
 * <ul>
 *   <li>Partition size (bytes)</li>
 *   <li>Consumed throughput (RCU/WCU)</li>
 *   <li>Leader status</li>
 *   <li>Replication lag</li>
 * </ul>
 *
 * <p>All service names follow the pattern {@code dynamodb.<scope>.<detail>} so
 * they are queryable through the standard {@code /metrics} endpoint.
 */
public class DynamoDBMetrics {

    // ── Service name constants ────────────────────────────────────────────────

    /** Top-level service name for global DynamoDB traffic/error signals. */
    public static final String SERVICE_DYNAMODB = "dynamodb";

    /** Prefix for per-table metric service names. */
    private static final String TABLE_PREFIX = "dynamodb.table.";

    /** Prefix for per-partition metric service names. */
    private static final String PARTITION_PREFIX = "dynamodb.partition.";

    private final MetricsCollector metricsCollector;

    public DynamoDBMetrics(MetricsCollector metricsCollector) {
        this.metricsCollector = Objects.requireNonNull(metricsCollector,
                "metricsCollector must not be null");
    }

    // ── Latency ───────────────────────────────────────────────────────────────

    /**
     * Records the end-to-end latency of a successful DynamoDB operation.
     *
     * @param tableId   the table the operation targeted
     * @param operation e.g. "PutItem", "GetItem", "Query"
     * @param latencyMs elapsed time in milliseconds
     */
    public void recordOperationLatency(String tableId, String operation, double latencyMs) {
        metricsCollector.recordLatency(SERVICE_DYNAMODB, latencyMs);
        metricsCollector.recordLatency(tableService(tableId), latencyMs);
    }

    // ── Traffic ───────────────────────────────────────────────────────────────

    /**
     * Records a successful (admitted) request for the given table.
     */
    public void recordRequest(String tableId) {
        metricsCollector.recordRequest(SERVICE_DYNAMODB);
        metricsCollector.recordRequest(tableService(tableId));
    }

    /**
     * Records a throttled request (ProvisionedThroughputExceededException).
     */
    public void recordThrottledRequest(String tableId) {
        metricsCollector.recordRequest(SERVICE_DYNAMODB);
        metricsCollector.recordRequest(tableService(tableId) + ".throttled");
        metricsCollector.recordError(tableService(tableId), 429);
    }

    // ── Errors ────────────────────────────────────────────────────────────────

    /**
     * Records a client or server error for the given table.
     *
     * @param tableId    the table the operation targeted
     * @param statusCode HTTP-equivalent status code (4xx client, 5xx server)
     */
    public void recordError(String tableId, int statusCode) {
        metricsCollector.recordError(SERVICE_DYNAMODB, statusCode);
        metricsCollector.recordError(tableService(tableId), statusCode);
    }

    // ── Saturation ────────────────────────────────────────────────────────────

    /**
     * Records the token-bucket fill level as a saturation signal (0.0–1.0).
     *
     * @param tableId    the table whose bucket is being reported
     * @param utilization fraction of capacity consumed (1.0 = fully saturated)
     */
    public void recordTokenBucketSaturation(String tableId, double utilization) {
        metricsCollector.recordSaturation(SERVICE_DYNAMODB, utilization);
        metricsCollector.recordSaturation(tableService(tableId), utilization);
    }

    // ── Per-table capacity metrics (NF-6.2) ───────────────────────────────────

    /**
     * Records consumed read capacity units for a table.
     *
     * @param tableId the table
     * @param rcu     fractional RCU consumed by the operation
     */
    public void recordConsumedRCU(String tableId, double rcu) {
        metricsCollector.recordRequest(tableService(tableId) + ".rcu");
        metricsCollector.recordLatency(tableService(tableId) + ".rcu", rcu);
    }

    /**
     * Records consumed write capacity units for a table.
     *
     * @param tableId the table
     * @param wcu     fractional WCU consumed by the operation
     */
    public void recordConsumedWCU(String tableId, double wcu) {
        metricsCollector.recordRequest(tableService(tableId) + ".wcu");
        metricsCollector.recordLatency(tableService(tableId) + ".wcu", wcu);
    }

    // ── Per-partition metrics (NF-6.3) ────────────────────────────────────────

    /**
     * Records the current size of a partition in bytes.
     *
     * @param partitionId the partition identifier
     * @param sizeBytes   current size in bytes
     */
    public void recordPartitionSize(String partitionId, long sizeBytes) {
        metricsCollector.recordLatency(partitionService(partitionId) + ".size", sizeBytes);
    }

    /**
     * Records the consumed throughput for a partition.
     *
     * @param partitionId  the partition identifier
     * @param consumedRCU  read capacity units consumed
     * @param consumedWCU  write capacity units consumed
     */
    public void recordPartitionThroughput(String partitionId, long consumedRCU, long consumedWCU) {
        metricsCollector.recordLatency(partitionService(partitionId) + ".rcu", consumedRCU);
        metricsCollector.recordLatency(partitionService(partitionId) + ".wcu", consumedWCU);
    }

    /**
     * Records whether a partition currently has an active leader (1.0) or not (0.0).
     *
     * @param partitionId the partition identifier
     * @param hasLeader   {@code true} if a valid leader lease is held
     */
    public void recordLeaderStatus(String partitionId, boolean hasLeader) {
        metricsCollector.recordSaturation(partitionService(partitionId) + ".leader",
                hasLeader ? 1.0 : 0.0);
    }

    /**
     * Records the replication lag (in LSN units) for a partition.
     *
     * @param partitionId the partition identifier
     * @param lagLsn      number of LSN entries the slowest follower is behind the leader
     */
    public void recordReplicationLag(String partitionId, long lagLsn) {
        metricsCollector.recordLatency(partitionService(partitionId) + ".replication-lag", lagLsn);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private String tableService(String tableId) {
        return TABLE_PREFIX + tableId;
    }

    private String partitionService(String partitionId) {
        return PARTITION_PREFIX + partitionId;
    }
}

package com.mycloud.dynamodb.admission;

import com.mycloud.dynamodb.model.ConsistencyMode;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.TokenBucketState;
import com.mycloud.observability.MetricsCollector;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Central admission control service that enforces provisioned throughput limits
 * per table using token buckets (Requisitos 8.1–8.8).
 *
 * <p>Maintains separate RCU and WCU token buckets per table. Partition-level
 * buckets provide defense-in-depth against hot-partition abuse (Requisito 8.5).
 * Capacity cost rules follow DynamoDB semantics (Requisito 8.6):
 * <ul>
 *   <li>ConsistentRead: 1 RCU per item ≤ 4 KB; ceil(size/4096) RCU for larger items</li>
 *   <li>EventuallyConsistentRead: 0.5 RCU per item ≤ 4 KB</li>
 *   <li>Write: 1 WCU per item ≤ 1 KB; ceil(size/1024) WCU for larger items</li>
 * </ul>
 *
 * <p>Observability integration records consumed and throttled events via
 * {@link MetricsCollector} (Requisito 8.8).
 */
public class GlobalAdmissionControl {

    private static final int READ_BLOCK_BYTES  = 4096;
    private static final int WRITE_BLOCK_BYTES = 1024;

    /** Metric service name used when recording GAC events. */
    private static final String METRICS_SERVICE = "dynamodb.gac";

    private final ConcurrentHashMap<String, TokenBucket> readBuckets  = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, TokenBucket> writeBuckets = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, ProvisionedThroughput> throughputs = new ConcurrentHashMap<>();

    private final MetricsCollector metricsCollector;

    public GlobalAdmissionControl(MetricsCollector metricsCollector) {
        this.metricsCollector = metricsCollector;
    }

    // -------------------------------------------------------------------------
    // Table lifecycle
    // -------------------------------------------------------------------------

    /**
     * Initialises token buckets for a newly created (or restored) table.
     *
     * @param tableId    unique table identifier
     * @param throughput provisioned read and write capacity
     */
    public void initTable(String tableId, ProvisionedThroughput throughput) {
        throughputs.put(tableId, throughput);
        readBuckets.put(tableId,  new TokenBucket(throughput.getReadCapacityUnits()));
        writeBuckets.put(tableId, new TokenBucket(throughput.getWriteCapacityUnits()));
    }

    // -------------------------------------------------------------------------
    // Admission
    // -------------------------------------------------------------------------

    /**
     * Attempts to consume {@code amount} capacity units of the given type for a table.
     *
     * <p>Refills the bucket based on elapsed wall-clock time before attempting
     * consumption, so callers do not need to drive the refill cycle manually.
     *
     * @param tableId unique table identifier
     * @param unit    {@link CapacityUnit#READ_CAPACITY_UNIT} or
     *                {@link CapacityUnit#WRITE_CAPACITY_UNIT}
     * @param amount  fractional capacity units to consume (e.g. 0.5 for eventual read)
     * @return {@code true} if tokens were available and consumed; {@code false} if throttled
     */
    public boolean tryConsume(String tableId, CapacityUnit unit, double amount) {
        TokenBucket bucket = bucketFor(tableId, unit);
        if (bucket == null) {
            return false;
        }

        bucket.refillBasedOnTime(System.currentTimeMillis());
        boolean granted = bucket.tryConsume(amount);

        if (granted) {
            metricsCollector.recordRequest(METRICS_SERVICE);
        } else {
            metricsCollector.recordError(METRICS_SERVICE, 429);
        }

        return granted;
    }

    // -------------------------------------------------------------------------
    // Capacity adjustment (Requisito 8.7)
    // -------------------------------------------------------------------------

    /**
     * Replaces the token buckets for a table with new ones reflecting updated throughput.
     *
     * <p>The fill level is preserved proportionally: if the old bucket was 60 % full,
     * the new bucket starts at 60 % of its new maximum.
     *
     * @param tableId       unique table identifier
     * @param newThroughput updated provisioned throughput
     */
    public void adjustCapacity(String tableId, ProvisionedThroughput newThroughput) {
        throughputs.put(tableId, newThroughput);

        readBuckets.compute(tableId, (id, old) ->
                createAdjustedBucket(old, newThroughput.getReadCapacityUnits()));

        writeBuckets.compute(tableId, (id, old) ->
                createAdjustedBucket(old, newThroughput.getWriteCapacityUnits()));
    }

    // -------------------------------------------------------------------------
    // State inspection
    // -------------------------------------------------------------------------

    /**
     * Returns a snapshot of the current token bucket state for the given table.
     *
     * @param tableId unique table identifier
     * @return current {@link TokenBucketState}, or {@code null} if the table is unknown
     */
    public TokenBucketState getState(String tableId) {
        TokenBucket readBucket  = readBuckets.get(tableId);
        TokenBucket writeBucket = writeBuckets.get(tableId);
        ProvisionedThroughput tp = throughputs.get(tableId);

        if (readBucket == null || writeBucket == null || tp == null) {
            return null;
        }

        return new TokenBucketState(
                tableId,
                readBucket.availableTokens(),
                writeBucket.availableTokens(),
                tp.getReadCapacityUnits()  * 300.0,   // maxTokens = rate × burstWindow
                tp.getWriteCapacityUnits() * 300.0,
                tp.getReadCapacityUnits(),
                tp.getWriteCapacityUnits(),
                System.currentTimeMillis()
        );
    }

    // -------------------------------------------------------------------------
    // Cost calculation helpers (Requisito 8.6)
    // -------------------------------------------------------------------------

    /**
     * Calculates the RCU cost for reading an item.
     *
     * @param itemSizeBytes item size in bytes
     * @param mode          {@link ConsistencyMode#STRONG} or {@link ConsistencyMode#EVENTUAL}
     * @return fractional RCU cost
     */
    public double calculateReadCost(int itemSizeBytes, ConsistencyMode mode) {
        double blocks = Math.ceil(Math.max(1, itemSizeBytes) / (double) READ_BLOCK_BYTES);
        return mode == ConsistencyMode.STRONG ? blocks : blocks * 0.5;
    }

    /**
     * Calculates the WCU cost for writing an item.
     *
     * @param itemSizeBytes item size in bytes
     * @return WCU cost (always ≥ 1)
     */
    public double calculateWriteCost(int itemSizeBytes) {
        return Math.ceil(Math.max(1, itemSizeBytes) / (double) WRITE_BLOCK_BYTES);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private TokenBucket bucketFor(String tableId, CapacityUnit unit) {
        return unit == CapacityUnit.READ_CAPACITY_UNIT
                ? readBuckets.get(tableId)
                : writeBuckets.get(tableId);
    }

    /**
     * Creates a new bucket at the new rate, preserving the proportional fill level
     * of the old bucket when one exists.
     */
    private TokenBucket createAdjustedBucket(TokenBucket old, long newRate) {
        TokenBucket fresh = new TokenBucket(newRate);
        if (old != null) {
            double proportion = Math.min(1.0, old.availableTokens() / (newRate * 300.0));
            double initialTokens = proportion * newRate * 300.0;
            // Drain the fresh bucket to the proportional level
            double excess = fresh.availableTokens() - initialTokens;
            if (excess > 0) {
                fresh.tryConsume(excess);
            }
        }
        return fresh;
    }
}

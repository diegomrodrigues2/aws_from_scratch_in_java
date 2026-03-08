package com.mycloud.dynamodb.metering;

import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.pipeline.CDCConsumer;
import com.mycloud.dynamodb.pipeline.PartitionContext;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.DoubleAdder;

/**
 * Tracks capacity consumed by write and read operations for billing purposes.
 *
 * <h2>Observer pattern (GoF)</h2>
 * <ul>
 *   <li>Implements {@link CDCConsumer} to receive write-committed notifications
 *       from {@code WritePipeline} — no polling required.</li>
 *   <li>Exposes {@link #registerObserver} / {@link #notifyObservers} so downstream
 *       billing aggregators can subscribe to {@link MeteringRecord} events.</li>
 * </ul>
 *
 * <h2>WCU calculation (Req 8.6)</h2>
 * 1 WCU per item write of up to 1 KB. Item size is estimated from the WAL entry's
 * attribute map; each attribute contributes {@code (keyLen + valueLen) * 2} bytes.
 *
 * <h2>RCU calculation (Req 8.6)</h2>
 * Read metering is recorded explicitly via {@link #recordRead} by the ReadPipeline:
 * 1 RCU per item ≤ 4 KB for ConsistentRead, 0.5 RCU for EventuallyConsistentRead.
 *
 * <p>Requisito: 16.10
 */
public class MeteringService implements CDCConsumer {

    /** Bytes per WCU unit (1 KB). */
    private static final int WCU_UNIT_BYTES = 1024;

    /** Bytes per RCU unit (4 KB). */
    private static final int RCU_UNIT_BYTES = 4 * 1024;

    /** Accumulated WCU per tableId since last reset. */
    private final ConcurrentHashMap<String, DoubleAdder> wcuAccumulators = new ConcurrentHashMap<>();

    /** Accumulated RCU per tableId since last reset. */
    private final ConcurrentHashMap<String, DoubleAdder> rcuAccumulators = new ConcurrentHashMap<>();

    private final CopyOnWriteArrayList<MeteringObserver> observers = new CopyOnWriteArrayList<>();

    public MeteringService() {}

    // ── CDCConsumer (Observer — receives write events from WritePipeline) ─────

    /**
     * Called by {@code WritePipeline} after a write is committed to quorum.
     * Calculates WCU consumed and notifies billing observers.
     */
    @Override
    public void onWriteCommitted(WALEntry entry, PartitionContext context) {
        Objects.requireNonNull(entry, "entry must not be null");

        // DELETE_ITEM consumes 1 WCU regardless of item size
        double wcu = (entry.getOperationType() == OperationType.DELETE_ITEM)
                ? 1.0
                : calculateWcu(estimateItemSizeBytes(entry));

        String tableId = resolveTableId(entry, context);
        wcuAccumulators.computeIfAbsent(tableId, id -> new DoubleAdder()).add(wcu);

        MeteringRecord record = new MeteringRecord(tableId, 0.0, wcu, entry.getTimestamp());
        notifyObservers(record);
    }

    // ── Read metering (called explicitly by ReadPipeline) ─────────────────────

    /**
     * Records RCU consumed by a read operation.
     *
     * @param tableId       the table being read
     * @param itemSizeBytes the size of the returned item in bytes (0 if not found)
     * @param consistentRead {@code true} for ConsistentRead (1 RCU per 4 KB),
     *                       {@code false} for EventuallyConsistentRead (0.5 RCU per 4 KB)
     */
    public void recordRead(String tableId, long itemSizeBytes, boolean consistentRead) {
        Objects.requireNonNull(tableId, "tableId must not be null");

        double rcu = calculateRcu(itemSizeBytes, consistentRead);
        rcuAccumulators.computeIfAbsent(tableId, id -> new DoubleAdder()).add(rcu);

        MeteringRecord record = new MeteringRecord(tableId, rcu, 0.0, System.currentTimeMillis());
        notifyObservers(record);
    }

    // ── Observer management ───────────────────────────────────────────────────

    /**
     * Registers a downstream observer to receive metering records.
     *
     * @param observer the observer to add; must not be null
     */
    public void registerObserver(MeteringObserver observer) {
        observers.add(Objects.requireNonNull(observer, "observer must not be null"));
    }

    /**
     * Notifies all registered observers of a new metering record.
     */
    public void notifyObservers(MeteringRecord record) {
        for (MeteringObserver observer : observers) {
            observer.onMeteringRecord(record);
        }
    }

    // ── Accumulated totals (for billing queries) ──────────────────────────────

    /**
     * Returns the total WCU accumulated for the given table since service start.
     */
    public double getTotalWcu(String tableId) {
        DoubleAdder adder = wcuAccumulators.get(tableId);
        return adder != null ? adder.sum() : 0.0;
    }

    /**
     * Returns the total RCU accumulated for the given table since service start.
     */
    public double getTotalRcu(String tableId) {
        DoubleAdder adder = rcuAccumulators.get(tableId);
        return adder != null ? adder.sum() : 0.0;
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /**
     * Calculates WCU: ceil(itemSizeBytes / 1 KB), minimum 1.
     */
    private double calculateWcu(long itemSizeBytes) {
        if (itemSizeBytes <= 0) return 1.0;
        return Math.ceil((double) itemSizeBytes / WCU_UNIT_BYTES);
    }

    /**
     * Calculates RCU: ceil(itemSizeBytes / 4 KB) for ConsistentRead,
     * half that for EventuallyConsistentRead. Minimum 0.5 for eventual, 1 for consistent.
     */
    private double calculateRcu(long itemSizeBytes, boolean consistentRead) {
        if (itemSizeBytes <= 0) {
            return consistentRead ? 1.0 : 0.5;
        }
        double units = Math.ceil((double) itemSizeBytes / RCU_UNIT_BYTES);
        return consistentRead ? units : units * 0.5;
    }

    /**
     * Estimates item size in bytes from the WAL entry's attribute map.
     * Each attribute contributes {@code (keyLen + valueLen) * 2} bytes.
     */
    private long estimateItemSizeBytes(WALEntry entry) {
        if (entry.getItem() == null || entry.getItem().isEmpty()) return 0L;
        long size = 0L;
        for (var e : entry.getItem().entrySet()) {
            String key = e.getKey();
            String val = e.getValue() != null && e.getValue().getValue() != null
                    ? e.getValue().getValue().toString() : "";
            size += (long) (key.length() + val.length()) * 2;
        }
        return size;
    }

    /**
     * Resolves the tableId from the WAL entry's partitionId.
     * The partitionId is used as the billing key since PartitionContext does not
     * carry a tableId; callers that need table-level aggregation should use
     * {@link #recordRead(String, long, boolean)} with the explicit tableId.
     */
    private String resolveTableId(WALEntry entry, PartitionContext context) {
        return entry.getPartitionId();
    }
}

package com.mycloud.dynamodb.metering;

/**
 * Immutable billing record capturing capacity consumed by a single operation.
 *
 * <p>Requisito: 16.10
 */
public final class MeteringRecord {

    private final String tableId;
    private final double consumedReadCapacityUnits;
    private final double consumedWriteCapacityUnits;
    private final long timestamp;

    public MeteringRecord(String tableId,
                          double consumedReadCapacityUnits,
                          double consumedWriteCapacityUnits,
                          long timestamp) {
        this.tableId = tableId;
        this.consumedReadCapacityUnits = consumedReadCapacityUnits;
        this.consumedWriteCapacityUnits = consumedWriteCapacityUnits;
        this.timestamp = timestamp;
    }

    public String getTableId() { return tableId; }
    public double getConsumedReadCapacityUnits() { return consumedReadCapacityUnits; }
    public double getConsumedWriteCapacityUnits() { return consumedWriteCapacityUnits; }
    public long getTimestamp() { return timestamp; }

    @Override
    public String toString() {
        return "MeteringRecord{tableId='" + tableId + '\''
                + ", rcu=" + consumedReadCapacityUnits
                + ", wcu=" + consumedWriteCapacityUnits
                + ", ts=" + timestamp + '}';
    }
}

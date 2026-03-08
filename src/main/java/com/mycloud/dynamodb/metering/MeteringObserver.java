package com.mycloud.dynamodb.metering;

/**
 * Observer interface for metering events (GoF Observer).
 *
 * <p>Implementations receive billing records after each operation is metered.
 * Typical consumers: billing aggregators, observability exporters.
 *
 * <p>Requisito: 16.10
 */
public interface MeteringObserver {

    /**
     * Called after a metering record is generated for a completed operation.
     *
     * @param record the billing record for the operation
     */
    void onMeteringRecord(MeteringRecord record);
}

package com.mycloud.dynamodb.admission;

/**
 * Identifies whether a capacity operation consumes Read or Write Capacity Units.
 *
 * <p>Used by {@link GlobalAdmissionControl} to route consumption to the correct
 * token bucket (RCU vs WCU) per table (Requisitos 8.1, 8.6).
 */
public enum CapacityUnit {
    READ_CAPACITY_UNIT,
    WRITE_CAPACITY_UNIT
}

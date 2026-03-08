package com.mycloud.dynamodb.admin;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Structured event emitted by {@link AutoAdmin} for split, heal, migration and failover
 * operations. Satisfies NF-6.4: events are queryable by table and time interval.
 *
 * <p>Requirements: NF-6.4
 */
public final class AdminEvent {

    /** Type of administrative operation that produced this event. */
    public enum EventType {
        SPLIT,
        HEAL,
        MIGRATION,
        FAILOVER
    }

    /** Outcome of the operation. */
    public enum Outcome {
        SUCCESS,
        FAILURE
    }

    private final EventType eventType;
    private final Outcome outcome;
    private final String tableId;
    private final String partitionId;
    private final long timestampMs;
    private final Map<String, String> details;

    public AdminEvent(EventType eventType, Outcome outcome,
                      String tableId, String partitionId,
                      long timestampMs, Map<String, String> details) {
        this.eventType = Objects.requireNonNull(eventType, "eventType must not be null");
        this.outcome = Objects.requireNonNull(outcome, "outcome must not be null");
        this.tableId = tableId != null ? tableId : "";
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.timestampMs = timestampMs;
        this.details = details != null
                ? Collections.unmodifiableMap(details)
                : Collections.emptyMap();
    }

    public EventType getEventType() { return eventType; }
    public Outcome getOutcome() { return outcome; }
    public String getTableId() { return tableId; }
    public String getPartitionId() { return partitionId; }
    public long getTimestampMs() { return timestampMs; }
    public Map<String, String> getDetails() { return details; }

    @Override
    public String toString() {
        return "AdminEvent{type=" + eventType
                + ", outcome=" + outcome
                + ", tableId=" + tableId
                + ", partitionId=" + partitionId
                + ", ts=" + timestampMs
                + ", details=" + details + "}";
    }
}

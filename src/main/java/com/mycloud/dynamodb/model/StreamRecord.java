package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public class StreamRecord {

    private final String sequenceNumber;
    private final EventType eventType;
    private final Map<String, AttributeValue> keys;
    private final Map<String, AttributeValue> oldImage; // nullable
    private final Map<String, AttributeValue> newImage; // nullable
    private final long timestamp;

    public StreamRecord(String sequenceNumber, EventType eventType,
                        Map<String, AttributeValue> keys,
                        Map<String, AttributeValue> oldImage,
                        Map<String, AttributeValue> newImage,
                        long timestamp) {
        this.sequenceNumber = Objects.requireNonNull(sequenceNumber, "sequenceNumber must not be null");
        this.eventType = Objects.requireNonNull(eventType, "eventType must not be null");
        this.keys = Collections.unmodifiableMap(Objects.requireNonNull(keys, "keys must not be null"));
        this.oldImage = oldImage != null ? Collections.unmodifiableMap(oldImage) : null;
        this.newImage = newImage != null ? Collections.unmodifiableMap(newImage) : null;
        this.timestamp = timestamp;
    }

    public String getSequenceNumber() { return sequenceNumber; }
    public EventType getEventType() { return eventType; }
    public Map<String, AttributeValue> getKeys() { return keys; }
    /** May be null for INSERT events or KEYS_ONLY/NEW_IMAGE view types. */
    public Map<String, AttributeValue> getOldImage() { return oldImage; }
    /** May be null for REMOVE events or KEYS_ONLY/OLD_IMAGE view types. */
    public Map<String, AttributeValue> getNewImage() { return newImage; }
    public long getTimestamp() { return timestamp; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StreamRecord)) return false;
        StreamRecord that = (StreamRecord) o;
        return timestamp == that.timestamp
                && Objects.equals(sequenceNumber, that.sequenceNumber)
                && eventType == that.eventType
                && Objects.equals(keys, that.keys)
                && Objects.equals(oldImage, that.oldImage)
                && Objects.equals(newImage, that.newImage);
    }

    @Override
    public int hashCode() {
        return Objects.hash(sequenceNumber, eventType, keys, oldImage, newImage, timestamp);
    }
}

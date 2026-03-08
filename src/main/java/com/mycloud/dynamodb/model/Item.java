package com.mycloud.dynamodb.model;

import com.mycloud.dynamodb.exception.ValidationException;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

public class Item {

    /** Maximum allowed item size in bytes (400 KB). */
    public static final int MAX_SIZE_BYTES = 400 * 1024;

    private final Map<String, AttributeValue> attributes;
    private final String partitionKey;
    private final String sortKey; // nullable

    public Item(String partitionKey, String sortKey, Map<String, AttributeValue> attributes) {
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.attributes = Collections.unmodifiableMap(
                Objects.requireNonNull(attributes, "attributes must not be null"));
        validateSize();
    }

    private void validateSize() {
        int size = estimateSizeBytes();
        if (size > MAX_SIZE_BYTES) {
            throw new ValidationException(
                    "Item size " + size + " bytes exceeds the 400 KB limit");
        }
    }

    /** Rough byte estimate: sum of key lengths + value string lengths. */
    private int estimateSizeBytes() {
        int total = partitionKey.length();
        if (sortKey != null) total += sortKey.length();
        for (Map.Entry<String, AttributeValue> entry : attributes.entrySet()) {
            total += entry.getKey().length();
            total += entry.getValue().getValue().toString().length();
        }
        return total;
    }

    public String getPartitionKey() {
        return partitionKey;
    }

    /** May be null for tables without a sort key. */
    public String getSortKey() {
        return sortKey;
    }

    public Map<String, AttributeValue> getAttributes() {
        return attributes;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof Item)) return false;
        Item that = (Item) o;
        return Objects.equals(partitionKey, that.partitionKey)
                && Objects.equals(sortKey, that.sortKey)
                && Objects.equals(attributes, that.attributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(partitionKey, sortKey, attributes);
    }
}

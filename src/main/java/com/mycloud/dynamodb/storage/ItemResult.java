package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Value object returned by storage read operations, holding the item's
 * primary key components and its attribute map.
 */
public class ItemResult {

    private final String partitionKey;
    private final String sortKey; // nullable
    private final Map<String, AttributeValue> attributes;

    public ItemResult(String partitionKey, String sortKey, Map<String, AttributeValue> attributes) {
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.attributes = attributes != null
                ? Collections.unmodifiableMap(attributes)
                : Collections.emptyMap();
    }

    public String getPartitionKey() { return partitionKey; }

    /** May be null for tables without a sort key. */
    public String getSortKey() { return sortKey; }

    public Map<String, AttributeValue> getAttributes() { return attributes; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ItemResult)) return false;
        ItemResult that = (ItemResult) o;
        return Objects.equals(partitionKey, that.partitionKey)
                && Objects.equals(sortKey, that.sortKey)
                && Objects.equals(attributes, that.attributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(partitionKey, sortKey, attributes);
    }

    @Override
    public String toString() {
        return "ItemResult{partitionKey='" + partitionKey + "', sortKey='" + sortKey + "'}";
    }
}

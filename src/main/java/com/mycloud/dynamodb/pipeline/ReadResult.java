package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.model.AttributeValue;

import java.util.Collections;
import java.util.Map;
import java.util.Objects;

/**
 * Value object representing the outcome of a {@link ReadPipeline} read operation.
 *
 * <p>Use the static factory methods {@link #found(String, String, Map)} and
 * {@link #notFound()} to construct instances.
 *
 * <p>Satisfies Requirements 5.5, 5.6, 5.7.
 */
public final class ReadResult {

    private final boolean found;
    private final String partitionKey;
    private final String sortKey;
    private final Map<String, AttributeValue> item; // null when not found

    private ReadResult(boolean found, String partitionKey, String sortKey,
                       Map<String, AttributeValue> item) {
        this.found = found;
        this.partitionKey = partitionKey;
        this.sortKey = sortKey;
        this.item = item;
    }

    /**
     * Creates a result for an item that was found.
     *
     * @param partitionKey the item's partition key
     * @param sortKey      the item's sort key (may be null for tables without sort key)
     * @param attributes   the item's attribute map; must not be null
     * @return a found ReadResult
     */
    public static ReadResult found(String partitionKey, String sortKey,
                                   Map<String, AttributeValue> attributes) {
        Objects.requireNonNull(attributes, "attributes must not be null");
        return new ReadResult(true, partitionKey, sortKey,
                Collections.unmodifiableMap(attributes));
    }

    /**
     * Creates a result representing a missing item (Req 5.7).
     *
     * @return a not-found ReadResult
     */
    public static ReadResult notFound() {
        return new ReadResult(false, null, null, null);
    }

    /** Returns {@code true} if the item was found in the partition. */
    public boolean isFound() { return found; }

    /** The item's partition key, or {@code null} when not found. */
    public String getPartitionKey() { return partitionKey; }

    /** The item's sort key, or {@code null} when not found or table has no sort key. */
    public String getSortKey() { return sortKey; }

    /**
     * The item's attributes, possibly filtered by a ProjectionExpression.
     * Returns {@code null} when the item was not found.
     */
    public Map<String, AttributeValue> getItem() { return item; }

    @Override
    public String toString() {
        return found
                ? "ReadResult{found, partitionKey='" + partitionKey + "', sortKey='" + sortKey + "'}"
                : "ReadResult{notFound}";
    }
}

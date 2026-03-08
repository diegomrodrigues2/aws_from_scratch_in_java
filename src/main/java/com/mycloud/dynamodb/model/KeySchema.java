package com.mycloud.dynamodb.model;

import java.util.Objects;

public class KeySchema {

    private final AttributeDefinition partitionKey;
    private final AttributeDefinition sortKey; // nullable

    public KeySchema(AttributeDefinition partitionKey, AttributeDefinition sortKey) {
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
    }

    public AttributeDefinition getPartitionKey() {
        return partitionKey;
    }

    /** May be null for tables without a sort key. */
    public AttributeDefinition getSortKey() {
        return sortKey;
    }

    public boolean hasSortKey() {
        return sortKey != null;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof KeySchema)) return false;
        KeySchema that = (KeySchema) o;
        return Objects.equals(partitionKey, that.partitionKey) && Objects.equals(sortKey, that.sortKey);
    }

    @Override
    public int hashCode() {
        return Objects.hash(partitionKey, sortKey);
    }
}

package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class LSIDefinition {

    private final String indexName;
    private final AttributeDefinition sortKey;
    private final ProjectionType projectionType;
    private final List<String> nonKeyAttributes;

    public LSIDefinition(String indexName, AttributeDefinition sortKey,
                         ProjectionType projectionType, List<String> nonKeyAttributes) {
        this.indexName = Objects.requireNonNull(indexName, "indexName must not be null");
        this.sortKey = Objects.requireNonNull(sortKey, "sortKey must not be null");
        this.projectionType = Objects.requireNonNull(projectionType, "projectionType must not be null");
        this.nonKeyAttributes = Collections.unmodifiableList(
                Objects.requireNonNull(nonKeyAttributes, "nonKeyAttributes must not be null"));
    }

    public String getIndexName() { return indexName; }
    public AttributeDefinition getSortKey() { return sortKey; }
    public ProjectionType getProjectionType() { return projectionType; }
    public List<String> getNonKeyAttributes() { return nonKeyAttributes; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof LSIDefinition)) return false;
        LSIDefinition that = (LSIDefinition) o;
        return Objects.equals(indexName, that.indexName)
                && Objects.equals(sortKey, that.sortKey)
                && projectionType == that.projectionType
                && Objects.equals(nonKeyAttributes, that.nonKeyAttributes);
    }

    @Override
    public int hashCode() {
        return Objects.hash(indexName, sortKey, projectionType, nonKeyAttributes);
    }
}

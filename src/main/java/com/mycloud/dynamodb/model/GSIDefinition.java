package com.mycloud.dynamodb.model;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class GSIDefinition {

    private final String indexName;
    private final AttributeDefinition partitionKey;
    private final AttributeDefinition sortKey; // nullable
    private final ProjectionType projectionType;
    private final List<String> nonKeyAttributes;
    private final ProvisionedThroughput throughput;

    public GSIDefinition(String indexName, AttributeDefinition partitionKey,
                         AttributeDefinition sortKey, ProjectionType projectionType,
                         List<String> nonKeyAttributes, ProvisionedThroughput throughput) {
        this.indexName = Objects.requireNonNull(indexName, "indexName must not be null");
        this.partitionKey = Objects.requireNonNull(partitionKey, "partitionKey must not be null");
        this.sortKey = sortKey;
        this.projectionType = Objects.requireNonNull(projectionType, "projectionType must not be null");
        this.nonKeyAttributes = Collections.unmodifiableList(
                Objects.requireNonNull(nonKeyAttributes, "nonKeyAttributes must not be null"));
        this.throughput = Objects.requireNonNull(throughput, "throughput must not be null");
    }

    public String getIndexName() { return indexName; }
    public AttributeDefinition getPartitionKey() { return partitionKey; }
    /** May be null for GSIs without a sort key. */
    public AttributeDefinition getSortKey() { return sortKey; }
    public ProjectionType getProjectionType() { return projectionType; }
    public List<String> getNonKeyAttributes() { return nonKeyAttributes; }
    public ProvisionedThroughput getThroughput() { return throughput; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof GSIDefinition)) return false;
        GSIDefinition that = (GSIDefinition) o;
        return Objects.equals(indexName, that.indexName)
                && Objects.equals(partitionKey, that.partitionKey)
                && Objects.equals(sortKey, that.sortKey)
                && projectionType == that.projectionType
                && Objects.equals(nonKeyAttributes, that.nonKeyAttributes)
                && Objects.equals(throughput, that.throughput);
    }

    @Override
    public int hashCode() {
        return Objects.hash(indexName, partitionKey, sortKey, projectionType, nonKeyAttributes, throughput);
    }
}

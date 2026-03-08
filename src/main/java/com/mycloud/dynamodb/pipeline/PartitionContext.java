package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.storage.StorageNodeAdapter;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Value object carrying the replication topology for a single partition,
 * used by the WritePipeline to route commands to the correct nodes.
 */
public class PartitionContext {

    private final String partitionId;
    private final String replicationGroupId;
    private final String leaderId;
    private final List<StorageNodeAdapter> replicas;

    public PartitionContext(String partitionId, String replicationGroupId,
                            String leaderId, List<StorageNodeAdapter> replicas) {
        this.partitionId = Objects.requireNonNull(partitionId, "partitionId must not be null");
        this.replicationGroupId = Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        this.leaderId = Objects.requireNonNull(leaderId, "leaderId must not be null");
        this.replicas = replicas != null
                ? Collections.unmodifiableList(replicas)
                : Collections.emptyList();
    }

    public String getPartitionId() { return partitionId; }
    public String getReplicationGroupId() { return replicationGroupId; }
    public String getLeaderId() { return leaderId; }
    public List<StorageNodeAdapter> getReplicas() { return replicas; }
}

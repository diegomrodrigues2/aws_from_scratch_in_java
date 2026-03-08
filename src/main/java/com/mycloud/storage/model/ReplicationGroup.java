package com.mycloud.storage.model;

import java.util.List;
import java.util.Objects;

public record ReplicationGroup(
        String groupId,
        String shardId,
        List<Replica> replicas,
        String leaderId,
        long mapVersion
) {
    public ReplicationGroup {
        Objects.requireNonNull(groupId, "groupId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
        replicas = replicas == null ? List.of() : List.copyOf(replicas);
    }
}

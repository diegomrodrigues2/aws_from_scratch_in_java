package com.mycloud.storage.election;

import java.util.Objects;

public record LeaderChangeEvent(
        String replicationGroupId,
        String shardId,
        String previousLeaderId,
        String newLeaderId,
        boolean partitionUnavailable
) {
    public LeaderChangeEvent {
        Objects.requireNonNull(replicationGroupId, "replicationGroupId must not be null");
        Objects.requireNonNull(shardId, "shardId must not be null");
    }
}

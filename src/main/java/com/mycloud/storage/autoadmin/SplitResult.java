package com.mycloud.storage.autoadmin;

import com.mycloud.storage.model.MetadataPartition;

import java.util.List;

public record SplitResult(
        String bucketId,
        String originalShardId,
        String splitPoint,
        List<MetadataPartition> childPartitions,
        boolean rolledBack
) {
    public SplitResult {
        childPartitions = childPartitions == null ? List.of() : List.copyOf(childPartitions);
    }
}

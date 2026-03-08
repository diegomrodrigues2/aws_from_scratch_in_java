package com.mycloud.storage.metadata;

import com.mycloud.storage.model.MetadataPartition;

import java.util.List;

public record PartitionMap(List<MetadataPartition> partitions) {
    public PartitionMap {
        partitions = partitions == null ? List.of() : List.copyOf(partitions);
    }
}

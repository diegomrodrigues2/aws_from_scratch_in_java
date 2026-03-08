package com.mycloud.storage.dataplane;

import java.util.Objects;

public record StorageNodeInfo(
        String nodeId,
        String availabilityZone,
        StorageNodeConfig config
) {
    public StorageNodeInfo {
        Objects.requireNonNull(nodeId, "nodeId must not be null");
        Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        Objects.requireNonNull(config, "config must not be null");
    }
}

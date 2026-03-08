package com.mycloud.storage.dataplane;

import java.util.Map;

public record StorageNodeConfig(
        String nodeType,
        Map<String, String> metadata,
        FailureMode failureMode
) {
    public StorageNodeConfig {
        nodeType = nodeType == null ? "mock-storage-node" : nodeType;
        metadata = metadata == null ? Map.of() : Map.copyOf(metadata);
        failureMode = failureMode == null ? FailureMode.NONE : failureMode;
    }
}

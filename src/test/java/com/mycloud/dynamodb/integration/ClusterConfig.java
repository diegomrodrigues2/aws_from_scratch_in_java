package com.mycloud.dynamodb.integration;

import java.time.Duration;
import java.util.Map;

/**
 * Configuration record for test cluster setup.
 * 
 * @param nodeCount number of storage nodes (1, 3, or 5)
 * @param healthTimeout timeout for waiting for nodes to become healthy
 * @param gsiPropagationTimeout timeout for GSI CDC propagation
 * @param baseImageTag finch image tag for StorageNode
 * @param extraEnvVars additional environment variables for storage node containers
 * 
 * <p>Requirements: 1.7, NF-1.3
 */
public record ClusterConfig(
    int nodeCount,
    Duration healthTimeout,
    Duration gsiPropagationTimeout,
    String baseImageTag,
    Map<String, String> extraEnvVars
) {
    public ClusterConfig {
        if (nodeCount < 1 || nodeCount > 5) {
            throw new IllegalArgumentException("nodeCount must be between 1 and 5");
        }
        if (healthTimeout.isNegative() || healthTimeout.isZero()) {
            throw new IllegalArgumentException("healthTimeout must be positive");
        }
        if (gsiPropagationTimeout.isNegative() || gsiPropagationTimeout.isZero()) {
            throw new IllegalArgumentException("gsiPropagationTimeout must be positive");
        }
    }
}

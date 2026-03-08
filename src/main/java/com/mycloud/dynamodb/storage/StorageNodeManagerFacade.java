package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.StorageNodeStatus;

import java.util.Map;

/**
 * Minimal interface exposing the StorageNodeManager operations used by AutoAdmin.
 * Decouples AutoAdmin from the full compute dependency tree, enabling lightweight
 * test doubles without real container infrastructure.
 *
 * Requirements: 6.7, 13.9
 */
public interface StorageNodeManagerFacade {

    /** Returns an unmodifiable view of all currently tracked nodes. */
    Map<String, StorageNodeInfo> getNodes();

    /**
     * Performs a health check on the given storage node.
     *
     * @param nodeId the ID of the node to check
     * @return the current status
     */
    StorageNodeStatus healthCheck(String nodeId);

    /**
     * Replaces an unhealthy node by terminating it and launching a new one in the same AZ.
     *
     * @param nodeId the ID of the unhealthy node to replace
     * @return info about the newly launched replacement node
     */
    StorageNodeInfo replaceUnhealthyNode(String nodeId);
}

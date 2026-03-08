package com.mycloud.dynamodb.integration;

import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.storage.GrpcStorageNodeAdapterFactory;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;
import com.mycloud.dynamodb.storage.StorageNodeConfig;

import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Polls GetStatus gRPC on each node until all report NodeHealth.HEALTHY or timeout.
 * 
 * <p>This implementation calls the actual GetStatus gRPC endpoint on each storage node
 * to retrieve real-time health status. It provides detailed error messages including
 * the last known health status per node when timeouts occur.
 * 
 * <p>Requirements: 1.2, 1.5, NF-3.2
 */
public class ClusterHealthPoller {

    private static final Duration POLL_INTERVAL = Duration.ofMillis(500);
    private static final String STORAGE_SERVICE_ID = "dynamodb-storage";
    
    private final ServiceRegistry serviceRegistry;
    private final GrpcStorageNodeAdapterFactory adapterFactory;

    public ClusterHealthPoller(ServiceRegistry serviceRegistry) {
        this.serviceRegistry = serviceRegistry;
        this.adapterFactory = new GrpcStorageNodeAdapterFactory();
    }

    /**
     * Blocks until all nodes are HEALTHY or throws with last known status per node.
     * 
     * <p>Polls GetStatus gRPC on each storage node at regular intervals until all
     * nodes report NodeHealth.HEALTHY or the timeout is reached. On timeout, throws
     * a descriptive exception including the last known health status per node.
     * 
     * @param nodeIds list of node IDs to monitor
     * @param timeout maximum time to wait
     * @throws RuntimeException if timeout is reached before all nodes are healthy
     * 
     * <p>Requirements: 1.2, 1.5, NF-3.2
     */
    public void waitForHealthy(List<String> nodeIds, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        Map<String, NodeHealth> lastKnownStatus = new HashMap<>();
        Map<String, String> lastKnownError = new HashMap<>();

        System.out.println("Waiting for " + nodeIds.size() + " nodes to become HEALTHY...");

        while (Instant.now().isBefore(deadline)) {
            boolean allHealthy = true;

            for (String nodeId : nodeIds) {
                try {
                    NodeHealth health = checkNodeHealth(nodeId);
                    lastKnownStatus.put(nodeId, health);
                    lastKnownError.remove(nodeId);

                    if (health != NodeHealth.HEALTHY) {
                        allHealthy = false;
                    }
                } catch (Exception e) {
                    lastKnownStatus.put(nodeId, NodeHealth.UNHEALTHY);
                    lastKnownError.put(nodeId, e.getMessage());
                    allHealthy = false;
                }
            }

            if (allHealthy) {
                System.out.println("All " + nodeIds.size() + " nodes are HEALTHY");
                return;
            }

            // Wait before next poll
            try {
                Thread.sleep(POLL_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Interrupted while waiting for cluster health", e);
            }
        }

        // Timeout reached - build descriptive error message
        StringBuilder errorMsg = new StringBuilder(
            "Timeout waiting for cluster to become healthy after " + timeout.getSeconds() + "s. " +
            "Last known status:\n"
        );
        
        for (String nodeId : nodeIds) {
            NodeHealth status = lastKnownStatus.getOrDefault(nodeId, NodeHealth.UNHEALTHY);
            errorMsg.append("  ").append(nodeId).append(": ").append(status);
            
            if (lastKnownError.containsKey(nodeId)) {
                errorMsg.append(" (error: ").append(lastKnownError.get(nodeId)).append(")");
            }
            
            errorMsg.append("\n");
        }
        
        throw new RuntimeException(errorMsg.toString());
    }

    /**
     * Blocks until a single node reaches a target health state.
     * 
     * <p>Polls GetStatus gRPC on the specified storage node until it reaches the
     * target health state or the timeout is reached. Useful for waiting for specific
     * state transitions like STARTING → HEALTHY during crash recovery.
     * 
     * @param nodeId the node ID to monitor
     * @param target the target health state
     * @param timeout maximum time to wait
     * @throws RuntimeException if timeout is reached
     * 
     * <p>Requirements: 1.5, NF-3.2
     */
    public void waitForState(String nodeId, NodeHealth target, Duration timeout) {
        Instant deadline = Instant.now().plus(timeout);
        NodeHealth lastKnown = null;
        String lastError = null;

        System.out.println("Waiting for node " + nodeId + " to reach state " + target + "...");

        while (Instant.now().isBefore(deadline)) {
            try {
                NodeHealth current = checkNodeHealth(nodeId);
                lastKnown = current;
                lastError = null;

                if (current == target) {
                    System.out.println("Node " + nodeId + " reached state " + target);
                    return;
                }
            } catch (Exception e) {
                lastKnown = NodeHealth.UNHEALTHY;
                lastError = e.getMessage();
            }

            try {
                Thread.sleep(POLL_INTERVAL.toMillis());
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new RuntimeException("Interrupted while waiting for node state", e);
            }
        }

        // Build descriptive error message
        String errorMsg = "Timeout waiting for node " + nodeId + " to reach state " + target +
            " after " + timeout.getSeconds() + "s. Current state: " + lastKnown;
        
        if (lastError != null) {
            errorMsg += " (last error: " + lastError + ")";
        }
        
        throw new RuntimeException(errorMsg);
    }

    /**
     * Checks the health of a single node by calling GetStatus gRPC.
     * 
     * <p>Creates a gRPC adapter for the node and calls GetStatus to retrieve
     * the current health status. The node's host and port are resolved from
     * the service registry.
     * 
     * @param nodeId the node ID to check
     * @return the current health status
     * @throws RuntimeException if the node is not registered or gRPC call fails
     */
    private NodeHealth checkNodeHealth(String nodeId) {
        // Resolve node from service registry
        Optional<ServiceInstance> instanceOpt = serviceRegistry.getAllInstances(STORAGE_SERVICE_ID)
            .stream()
            .filter(instance -> instance.instanceId().equals(nodeId))
            .findFirst();

        if (instanceOpt.isEmpty()) {
            throw new RuntimeException("Node " + nodeId + " not found in service registry");
        }

        ServiceInstance instance = instanceOpt.get();
        
        // Build config for gRPC adapter
        StorageNodeConfig config = StorageNodeConfig.builder()
            .nodeId(nodeId)
            .host(instance.host())
            .port(instance.port())
            .availabilityZone(instance.metadata().getOrDefault("az", "unknown"))
            .build();

        // Create adapter and call GetStatus gRPC
        try {
            StorageNodeAdapter adapter = adapterFactory.create(config);
            StorageNodeStatus status = adapter.getStatus();
            return status.getHealth();
        } catch (Exception e) {
            // If gRPC call fails, the node is likely not ready yet
            throw new RuntimeException("GetStatus failed for node " + nodeId + ": " + e.getMessage(), e);
        }
    }
}

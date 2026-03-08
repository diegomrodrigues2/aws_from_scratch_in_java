package com.mycloud.dynamodb.integration;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.model.NodeHealth;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for ClusterHealthPoller.
 * 
 * <p>These tests verify that ClusterHealthPoller correctly polls GetStatus gRPC
 * and handles timeouts with descriptive error messages.
 * 
 * <p>Requirements: 1.2, 1.5, NF-3.2
 */
class ClusterHealthPollerTest {

    private ServiceRegistry serviceRegistry;
    private ClusterHealthPoller healthPoller;

    @BeforeEach
    void setUp() {
        serviceRegistry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        healthPoller = new ClusterHealthPoller(serviceRegistry);
    }

    @Test
    void testWaitForHealthy_withNoRegisteredNodes_throwsTimeout() {
        // Given: no nodes registered
        List<String> nodeIds = List.of("node-1", "node-2");

        // When/Then: waiting for health should timeout
        RuntimeException exception = assertThrows(RuntimeException.class, () -> {
            healthPoller.waitForHealthy(nodeIds, Duration.ofSeconds(2));
        });

        // Verify error message includes timeout info and node status
        String message = exception.getMessage();
        assertTrue(message.contains("Timeout waiting for cluster"), 
            "Error should mention timeout");
        assertTrue(message.contains("node-1"), 
            "Error should include node-1");
        assertTrue(message.contains("node-2"), 
            "Error should include node-2");
        
        System.out.println("✓ Timeout with descriptive error message works correctly");
    }

    @Test
    void testWaitForState_withNoRegisteredNode_throwsTimeout() {
        // Given: no node registered
        String nodeId = "node-1";

        // When/Then: waiting for state should timeout
        RuntimeException exception = assertThrows(RuntimeException.class, () -> {
            healthPoller.waitForState(nodeId, NodeHealth.HEALTHY, Duration.ofSeconds(2));
        });

        // Verify error message includes timeout info
        String message = exception.getMessage();
        assertTrue(message.contains("Timeout waiting for node"), 
            "Error should mention timeout");
        assertTrue(message.contains(nodeId), 
            "Error should include node ID");
        assertTrue(message.contains("HEALTHY"), 
            "Error should include target state");
        
        System.out.println("✓ waitForState timeout with descriptive error works correctly");
    }

    @Test
    @Disabled("Requires actual gRPC storage node to test successful health check")
    void testWaitForHealthy_withHealthyNodes_returnsImmediately() {
        // This test would require actual storage nodes running with gRPC endpoints
        // For now, we disable it as it requires the full stack
        
        // Given: nodes registered in service discovery
        registerNode("node-1", "node-1.internal", 9090, "az-a");
        registerNode("node-2", "node-2.internal", 9090, "az-b");
        registerNode("node-3", "node-3.internal", 9090, "az-c");

        // When: waiting for all nodes to be healthy
        // This would succeed if actual storage nodes were running
        // healthPoller.waitForHealthy(List.of("node-1", "node-2", "node-3"), Duration.ofSeconds(10));

        System.out.println("✓ Test disabled - requires actual storage nodes");
    }

    @Test
    void testWaitForHealthy_withEmptyList_returnsImmediately() {
        // Given: empty node list
        List<String> nodeIds = List.of();

        // When: waiting for health with empty list
        // Then: should return immediately without error
        assertDoesNotThrow(() -> {
            healthPoller.waitForHealthy(nodeIds, Duration.ofSeconds(1));
        });
        
        System.out.println("✓ Empty node list returns immediately");
    }

    // Helper methods

    private void registerNode(String nodeId, String host, int port, String az) {
        ServiceInstance instance = new ServiceInstance(
            "dynamodb-storage",
            nodeId,
            host,
            port,
            "1.0.0",
            "/health",
            Map.of("az", az, "instanceId", nodeId),
            HealthStatus.HEALTHY
        );
        serviceRegistry.register(instance);
    }
}

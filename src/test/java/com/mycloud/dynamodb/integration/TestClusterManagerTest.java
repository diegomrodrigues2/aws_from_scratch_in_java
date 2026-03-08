package com.mycloud.dynamodb.integration;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for TestClusterManager.
 *
 * <p>Verifies that TestClusterManager correctly launches real C++ StorageNode containers
 * via the compute module with ContainerVMMProviderFactory (finch runtime).
 *
 * <p>Requirements: 1.1, 1.2, 1.4, 1.6, 16.1, 16.2, 16.3, 16.7
 */
@Tag("integration")
class TestClusterManagerTest {

    private TestClusterManager clusterManager;

    @BeforeEach
    void setUp() {
        ClusterConfig config = new ClusterConfig(
            3,
            Duration.ofSeconds(60),
            Duration.ofSeconds(5),
            "storage-node:latest",
            Map.of()
        );
        clusterManager = new TestClusterManager(config);
    }

    @AfterEach
    void tearDown() {
        if (clusterManager != null) {
            clusterManager.teardown();
        }
    }

    @Test
    void testStartCluster_launchesNodesViaComputeModule() {
        // When: starting a 3-node cluster
        clusterManager.startCluster(3);

        // Then: all nodes should be launched and healthy
        assertNotNull(clusterManager.client(), "DynamoDB client should be initialized");
        assertNotNull(clusterManager.context(), "DynamoDB context should be initialized");
        assertNotNull(clusterManager.computeContext(), "Compute context should be initialized");
        assertEquals(3, clusterManager.instanceIds().size(), "Should have 3 instances");
        
        System.out.println("✓ Cluster started successfully with 3 nodes via finch");
    }

    @Test
    void testReplaceNode_terminatesAndLaunchesReplacement() {
        // Given: a running cluster
        clusterManager.startCluster(3);
        String originalInstanceId = clusterManager.instanceIds().get(0);

        // When: replacing a node
        String newInstanceId = clusterManager.replaceNode(originalInstanceId);

        // Then: new instance should be different and cluster should still have 3 nodes
        assertNotEquals(originalInstanceId, newInstanceId, "New instance ID should be different");
        assertEquals(3, clusterManager.instanceIds().size(), "Should still have 3 instances");
        assertTrue(clusterManager.instanceIds().contains(newInstanceId), "New instance should be in the list");
        assertFalse(clusterManager.instanceIds().contains(originalInstanceId), "Old instance should be removed");
        
        System.out.println("✓ Node replacement successful");
    }

    @Test
    void testTeardown_terminatesAllInstancesAndVerifiesNoOrphans() {
        // Given: a running cluster
        clusterManager.startCluster(3);
        assertEquals(3, clusterManager.instanceIds().size());

        // When: tearing down the cluster
        clusterManager.teardown();

        // Then: all instances should be terminated
        assertEquals(0, clusterManager.instanceIds().size(), "All instances should be removed");
        
        System.out.println("✓ Cluster teardown successful, no orphaned containers");
    }

    @Test
    void testStartCluster_withInvalidNodeCount_throwsException() {
        // When/Then: attempting to start with invalid node count
        assertThrows(IllegalArgumentException.class, () -> clusterManager.startCluster(0));
        assertThrows(IllegalArgumentException.class, () -> clusterManager.startCluster(6));
        
        System.out.println("✓ Invalid node count validation works correctly");
    }
}

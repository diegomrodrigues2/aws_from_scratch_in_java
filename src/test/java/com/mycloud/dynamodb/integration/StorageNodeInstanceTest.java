package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.model.NodeHealth;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes unitários para StorageNodeInstance.
 */
class StorageNodeInstanceTest {

    @Test
    void createValidInstance() {
        StorageNodeInstance instance = new StorageNodeInstance(
            "i-12345",
            "storage-node-0",
            "node0.internal",
            9090,
            "az-a",
            NodeHealth.HEALTHY
        );
        
        assertEquals("i-12345", instance.instanceId());
        assertEquals("storage-node-0", instance.nodeId());
        assertEquals("node0.internal", instance.host());
        assertEquals(9090, instance.port());
        assertEquals("az-a", instance.availabilityZone());
        assertEquals(NodeHealth.HEALTHY, instance.health());
    }

    @Test
    void isHealthy_returnsTrue_whenHealthy() {
        StorageNodeInstance instance = new StorageNodeInstance(
            "i-1", "node-1", "host", 9090, "az-a", NodeHealth.HEALTHY
        );
        
        assertTrue(instance.isHealthy());
    }

    @Test
    void isHealthy_returnsFalse_whenUnhealthy() {
        StorageNodeInstance instance = new StorageNodeInstance(
            "i-1", "node-1", "host", 9090, "az-a", NodeHealth.UNHEALTHY
        );
        
        assertFalse(instance.isHealthy());
    }

    @Test
    void endpoint_returnsCorrectFormat() {
        StorageNodeInstance instance = new StorageNodeInstance(
            "i-1", "node-1", "localhost", 9090, "az-a", NodeHealth.HEALTHY
        );
        
        assertEquals("localhost:9090", instance.endpoint());
    }

    @Test
    void withHealth_createsNewInstanceWithUpdatedHealth() {
        StorageNodeInstance original = new StorageNodeInstance(
            "i-1", "node-1", "host", 9090, "az-a", NodeHealth.STARTING
        );
        
        StorageNodeInstance updated = original.withHealth(NodeHealth.HEALTHY);
        
        assertEquals(NodeHealth.STARTING, original.health());
        assertEquals(NodeHealth.HEALTHY, updated.health());
        assertEquals(original.instanceId(), updated.instanceId());
        assertEquals(original.nodeId(), updated.nodeId());
    }

    @Test
    void constructor_throwsException_whenInstanceIdNull() {
        assertThrows(IllegalArgumentException.class, () ->
            new StorageNodeInstance(null, "node-1", "host", 9090, "az-a", NodeHealth.HEALTHY)
        );
    }

    @Test
    void constructor_throwsException_whenPortInvalid() {
        assertThrows(IllegalArgumentException.class, () ->
            new StorageNodeInstance("i-1", "node-1", "host", 0, "az-a", NodeHealth.HEALTHY)
        );
        
        assertThrows(IllegalArgumentException.class, () ->
            new StorageNodeInstance("i-1", "node-1", "host", 70000, "az-a", NodeHealth.HEALTHY)
        );
    }

    @Test
    void constructor_throwsException_whenHealthNull() {
        assertThrows(IllegalArgumentException.class, () ->
            new StorageNodeInstance("i-1", "node-1", "host", 9090, "az-a", null)
        );
    }
}

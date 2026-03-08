package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.model.NodeHealth;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Testes unitários para TestClusterState.
 */
class TestClusterStateTest {

    @Test
    void createValidState() {
        StorageNodeInstance node1 = new StorageNodeInstance(
            "i-1", "node-1", "host1", 9090, "az-a", NodeHealth.HEALTHY
        );
        StorageNodeInstance node2 = new StorageNodeInstance(
            "i-2", "node-2", "host2", 9090, "az-b", NodeHealth.HEALTHY
        );
        
        TestClusterState state = new TestClusterState(
            List.of(node1, node2),
            Map.of("users", "users-uuid-123", "orders", "orders-uuid-456"),
            "http://localhost:8080"
        );
        
        assertEquals(2, state.nodeCount());
        assertEquals(2, state.tableCount());
        assertEquals("http://localhost:8080", state.controlPlaneEndpoint());
    }

    @Test
    void getTableName_returnsCorrectMapping() {
        TestClusterState state = new TestClusterState(
            List.of(),
            Map.of("users", "users-uuid-123", "orders", "orders-uuid-456"),
            "http://localhost:8080"
        );
        
        assertEquals("users-uuid-123", state.getTableName("users"));
        assertEquals("orders-uuid-456", state.getTableName("orders"));
        assertNull(state.getTableName("nonexistent"));
    }

    @Test
    void nodeCount_returnsCorrectValue() {
        StorageNodeInstance node = new StorageNodeInstance(
            "i-1", "node-1", "host", 9090, "az-a", NodeHealth.HEALTHY
        );
        
        TestClusterState state = new TestClusterState(
            List.of(node),
            Map.of(),
            "http://localhost:8080"
        );
        
        assertEquals(1, state.nodeCount());
    }

    @Test
    void tableCount_returnsCorrectValue() {
        TestClusterState state = new TestClusterState(
            List.of(),
            Map.of("table1", "table1-uuid", "table2", "table2-uuid", "table3", "table3-uuid"),
            "http://localhost:8080"
        );
        
        assertEquals(3, state.tableCount());
    }

    @Test
    void nodes_isUnmodifiable() {
        StorageNodeInstance node = new StorageNodeInstance(
            "i-1", "node-1", "host", 9090, "az-a", NodeHealth.HEALTHY
        );
        
        TestClusterState state = new TestClusterState(
            List.of(node),
            Map.of(),
            "http://localhost:8080"
        );
        
        assertThrows(UnsupportedOperationException.class, () ->
            state.nodes().add(new StorageNodeInstance(
                "i-2", "node-2", "host2", 9090, "az-b", NodeHealth.HEALTHY
            ))
        );
    }

    @Test
    void tableNames_isUnmodifiable() {
        TestClusterState state = new TestClusterState(
            List.of(),
            Map.of("table1", "table1-uuid"),
            "http://localhost:8080"
        );
        
        assertThrows(UnsupportedOperationException.class, () ->
            state.tableNames().put("table2", "table2-uuid")
        );
    }

    @Test
    void constructor_throwsException_whenNodesNull() {
        assertThrows(IllegalArgumentException.class, () ->
            new TestClusterState(null, Map.of(), "http://localhost:8080")
        );
    }

    @Test
    void constructor_throwsException_whenTableNamesNull() {
        assertThrows(IllegalArgumentException.class, () ->
            new TestClusterState(List.of(), null, "http://localhost:8080")
        );
    }

    @Test
    void constructor_throwsException_whenEndpointNull() {
        assertThrows(IllegalArgumentException.class, () ->
            new TestClusterState(List.of(), Map.of(), null)
        );
    }

    @Test
    void constructor_throwsException_whenEndpointBlank() {
        assertThrows(IllegalArgumentException.class, () ->
            new TestClusterState(List.of(), Map.of(), "   ")
        );
    }
}

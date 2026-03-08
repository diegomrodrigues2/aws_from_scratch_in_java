package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.model.WALEntry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link MockStorageNodeAdapter}.
 *
 * Validates Requirements 6.2, 6.3, 6.4, 6.10.
 */
class MockStorageNodeAdapterTest {

    private MockStorageNodeAdapter adapter;

    @BeforeEach
    void setUp() {
        adapter = new MockStorageNodeAdapter("node-1", "us-east-1a");
    }

    // -------------------------------------------------------------------------
    // WAL tests (Requirement 6.2)
    // -------------------------------------------------------------------------

    @Test
    void appendWAL_and_readWAL() {
        WALEntry entry = walEntry(1L, OperationType.PUT_ITEM, "pk1", "sk1",
                attrs("name", "Alice"));

        adapter.appendWAL(entry);
        WALEntry result = adapter.readWAL(1L);

        assertNotNull(result);
        assertEquals(1L, result.getLsn());
        assertEquals("pk1", result.getPartitionKey());
        assertEquals("sk1", result.getSortKey());
        assertEquals(OperationType.PUT_ITEM, result.getOperationType());
        assertEquals("Alice", result.getItem().get("name").getValue());
    }

    @Test
    void readWAL_returnsNull_forUnknownLSN() {
        assertNull(adapter.readWAL(999L));
    }

    // -------------------------------------------------------------------------
    // B-Tree tests (Requirement 6.3)
    // -------------------------------------------------------------------------

    @Test
    void putItem_and_getItem() {
        Map<String, AttributeValue> item = attrs("color", "blue");
        adapter.putItem("pk1", "sk1", item);

        ItemResult result = adapter.getItem("pk1", "sk1");

        assertNotNull(result);
        assertEquals("pk1", result.getPartitionKey());
        assertEquals("sk1", result.getSortKey());
        assertEquals("blue", result.getAttributes().get("color").getValue());
    }

    @Test
    void getItem_returnsNull_forMissingItem() {
        assertNull(adapter.getItem("unknown-pk", "unknown-sk"));
    }

    @Test
    void deleteItem_removesItem() {
        adapter.putItem("pk1", "sk1", attrs("x", "1"));
        adapter.deleteItem("pk1", "sk1");

        assertNull(adapter.getItem("pk1", "sk1"));
    }

    @Test
    void deleteItem_isIdempotent() {
        assertDoesNotThrow(() -> adapter.deleteItem("nonexistent-pk", "nonexistent-sk"));
    }

    @Test
    void rangeScan_returnsItemsInOrder() {
        adapter.putItem("pk1", "c", attrs("v", "3"));
        adapter.putItem("pk1", "a", attrs("v", "1"));
        adapter.putItem("pk1", "b", attrs("v", "2"));

        List<ItemResult> results = adapter.rangeScan("pk1", new SortKeyRange("a", "c"));

        assertEquals(3, results.size());
        assertEquals("a", results.get(0).getSortKey());
        assertEquals("b", results.get(1).getSortKey());
        assertEquals("c", results.get(2).getSortKey());
    }

    @Test
    void rangeScan_withUnboundedEnd() {
        adapter.putItem("pk1", "a", attrs("v", "1"));
        adapter.putItem("pk1", "b", attrs("v", "2"));
        adapter.putItem("pk1", "c", attrs("v", "3"));

        List<ItemResult> results = adapter.rangeScan("pk1", new SortKeyRange("b", null));

        assertEquals(2, results.size());
        assertEquals("b", results.get(0).getSortKey());
        assertEquals("c", results.get(1).getSortKey());
    }

    @Test
    void rangeScan_returnsEmpty_forUnknownPartition() {
        List<ItemResult> results = adapter.rangeScan("unknown-pk", new SortKeyRange("a", "z"));

        assertTrue(results.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Crash recovery (Requirement 6.4)
    // -------------------------------------------------------------------------

    @Test
    void crashRecovery_rebuildsStateFromWAL() {
        // Append WAL entries directly (bypassing B-Tree)
        adapter.appendWAL(walEntry(1L, OperationType.PUT_ITEM, "pk1", "sk1", attrs("name", "Alice")));
        adapter.appendWAL(walEntry(2L, OperationType.PUT_ITEM, "pk1", "sk2", attrs("name", "Bob")));
        adapter.appendWAL(walEntry(3L, OperationType.DELETE_ITEM, "pk1", "sk1", new HashMap<>()));

        // Simulate crash: clear B-Tree and replay WAL
        adapter.recoverFromWAL();

        assertNull(adapter.getItem("pk1", "sk1"), "deleted item should not exist after recovery");
        ItemResult bob = adapter.getItem("pk1", "sk2");
        assertNotNull(bob);
        assertEquals("Bob", bob.getAttributes().get("name").getValue());
    }

    // -------------------------------------------------------------------------
    // Failure modes (Requirement 6.10)
    // -------------------------------------------------------------------------

    @Test
    void failureMode_timeout_throwsOnWrite() {
        adapter.setFailureMode(FailureMode.TIMEOUT);

        assertThrows(RuntimeException.class,
                () -> adapter.appendWAL(walEntry(1L, OperationType.PUT_ITEM, "pk", "sk", attrs("k", "v"))));
    }

    @Test
    void failureMode_crash_throwsOnWrite() {
        adapter.setFailureMode(FailureMode.CRASH);

        assertThrows(RuntimeException.class,
                () -> adapter.putItem("pk", "sk", attrs("k", "v")));
    }

    @Test
    void failureMode_diskFull_throwsOnWrite() {
        adapter.setFailureMode(FailureMode.DISK_FULL);

        assertThrows(RuntimeException.class,
                () -> adapter.deleteItem("pk", "sk"));
    }

    @Test
    void failureMode_none_allowsWrites() {
        adapter.setFailureMode(FailureMode.NONE);

        assertDoesNotThrow(() -> {
            adapter.appendWAL(walEntry(1L, OperationType.PUT_ITEM, "pk", "sk", attrs("k", "v")));
            adapter.putItem("pk", "sk", attrs("k", "v"));
            adapter.deleteItem("pk", "sk");
        });
    }

    // -------------------------------------------------------------------------
    // Checkpoint (Requirement 6.6)
    // -------------------------------------------------------------------------

    @Test
    void checkpoint_recordsLatestLSN() {
        adapter.appendWAL(walEntry(1L, OperationType.PUT_ITEM, "pk", "sk1", attrs("k", "v")));
        adapter.appendWAL(walEntry(2L, OperationType.PUT_ITEM, "pk", "sk2", attrs("k", "v")));

        adapter.checkpoint();

        StorageNodeStatus status = adapter.getStatus();
        assertEquals(2L, status.getLastCheckpointLSN());
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private WALEntry walEntry(long lsn, OperationType op, String pk, String sk,
                               Map<String, AttributeValue> item) {
        return new WALEntry(lsn, "partition-1", op, pk, sk, item, System.currentTimeMillis(), "checksum-" + lsn);
    }

    private Map<String, AttributeValue> attrs(String key, String value) {
        Map<String, AttributeValue> map = new HashMap<>();
        map.put(key, new AttributeValue(AttributeType.STRING, value));
        return map;
    }
}

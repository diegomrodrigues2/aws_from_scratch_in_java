package com.mycloud.dynamodb.stream;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.EventType;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.StreamRecord;
import com.mycloud.dynamodb.model.StreamShard;
import com.mycloud.dynamodb.model.StreamViewType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.repository.InMemoryStreamRepository;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for StreamManager.
 * Validates: Requirements 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7
 */
class StreamManagerTest {

    private static final String TABLE_ID = "table-orders";
    private static final String PARTITION_ID = "partition-1";

    private StreamManager streamManager;
    private PartitionContext partitionContext;

    @BeforeEach
    void setUp() {
        streamManager = new StreamManager(new InMemoryStreamRepository(), StreamViewType.NEW_AND_OLD_IMAGES);
        partitionContext = new PartitionContext(
                PARTITION_ID, "rg-1", "leader-1", Collections.emptyList());
    }

    // -------------------------------------------------------------------------
    // Helper methods
    // -------------------------------------------------------------------------

    private String enableStreamAndRegisterPartition(StreamViewType viewType) {
        String streamId = streamManager.enableStream(TABLE_ID, viewType);
        streamManager.registerPartition(PARTITION_ID, TABLE_ID);
        return streamId;
    }

    private WALEntry walEntry(long lsn, OperationType op, String pk, Map<String, AttributeValue> item) {
        return new WALEntry(lsn, PARTITION_ID, op, pk, null, item, System.currentTimeMillis(), "chk-" + lsn);
    }

    private Map<String, AttributeValue> sampleItem(String nameValue) {
        Map<String, AttributeValue> item = new HashMap<>();
        item.put("name", new AttributeValue(AttributeType.STRING, nameValue));
        return item;
    }

    // -------------------------------------------------------------------------
    // Stream lifecycle
    // -------------------------------------------------------------------------

    @Test
    void enableStream_createsStream() {
        String streamId = streamManager.enableStream(TABLE_ID, StreamViewType.NEW_IMAGE);
        streamManager.registerPartition(PARTITION_ID, TABLE_ID);

        StreamDescription desc = streamManager.describeStream(streamId);

        assertEquals(streamId, desc.getStreamId());
        assertEquals(TABLE_ID, desc.getTableId());
    }

    // -------------------------------------------------------------------------
    // EventType mapping
    // -------------------------------------------------------------------------

    @Test
    void onWriteCommitted_generatesStreamRecord_withCorrectEventType_INSERT() {
        String streamId = enableStreamAndRegisterPartition(StreamViewType.NEW_IMAGE);
        WALEntry entry = walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("Alice"));

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamDescription desc = streamManager.describeStream(streamId);
        String shardId = desc.getShards().get(0).getShardId();
        ShardIterator it = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        List<StreamRecord> records = streamManager.getRecords(it, 10).getRecords();

        assertEquals(1, records.size());
        assertEquals(EventType.INSERT, records.get(0).getEventType());
    }

    @Test
    void onWriteCommitted_generatesStreamRecord_withCorrectEventType_MODIFY() {
        String streamId = enableStreamAndRegisterPartition(StreamViewType.NEW_IMAGE);
        WALEntry entry = walEntry(1L, OperationType.UPDATE_ITEM, "pk-1", sampleItem("Bob"));

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamDescription desc = streamManager.describeStream(streamId);
        String shardId = desc.getShards().get(0).getShardId();
        ShardIterator it = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        List<StreamRecord> records = streamManager.getRecords(it, 10).getRecords();

        assertEquals(1, records.size());
        assertEquals(EventType.MODIFY, records.get(0).getEventType());
    }

    @Test
    void onWriteCommitted_generatesStreamRecord_withCorrectEventType_REMOVE() {
        String streamId = enableStreamAndRegisterPartition(StreamViewType.NEW_IMAGE);
        WALEntry entry = walEntry(1L, OperationType.DELETE_ITEM, "pk-1", Collections.emptyMap());

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamDescription desc = streamManager.describeStream(streamId);
        String shardId = desc.getShards().get(0).getShardId();
        ShardIterator it = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        List<StreamRecord> records = streamManager.getRecords(it, 10).getRecords();

        assertEquals(1, records.size());
        assertEquals(EventType.REMOVE, records.get(0).getEventType());
    }

    // -------------------------------------------------------------------------
    // StreamViewType modes
    // -------------------------------------------------------------------------

    @Test
    void streamViewType_KEYS_ONLY_hasNoImages() {
        enableStreamAndRegisterPartition(StreamViewType.KEYS_ONLY);
        WALEntry entry = walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("Alice"));

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamRecord record = getFirstRecord();
        assertNull(record.getNewImage(), "KEYS_ONLY should have no newImage");
        assertNull(record.getOldImage(), "KEYS_ONLY should have no oldImage");
        assertFalse(record.getKeys().isEmpty(), "KEYS_ONLY should still have keys");
    }

    @Test
    void streamViewType_NEW_IMAGE_hasNewImage() {
        enableStreamAndRegisterPartition(StreamViewType.NEW_IMAGE);
        WALEntry entry = walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("Alice"));

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamRecord record = getFirstRecord();
        assertNotNull(record.getNewImage(), "NEW_IMAGE should have newImage");
        assertNull(record.getOldImage(), "NEW_IMAGE should have no oldImage");
    }

    @Test
    void streamViewType_OLD_IMAGE_hasNoNewImage() {
        enableStreamAndRegisterPartition(StreamViewType.OLD_IMAGE);
        WALEntry entry = walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("Alice"));

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamRecord record = getFirstRecord();
        assertNull(record.getNewImage(), "OLD_IMAGE should have no newImage");
        // oldImage is also null because WAL doesn't carry old image
        assertNull(record.getOldImage());
    }

    @Test
    void streamViewType_NEW_AND_OLD_IMAGES_hasNewImage() {
        enableStreamAndRegisterPartition(StreamViewType.NEW_AND_OLD_IMAGES);
        WALEntry entry = walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("Alice"));

        streamManager.onWriteCommitted(entry, partitionContext);

        StreamRecord record = getFirstRecord();
        assertNotNull(record.getNewImage(), "NEW_AND_OLD_IMAGES should have newImage for PUT");
    }

    // -------------------------------------------------------------------------
    // Record ordering
    // -------------------------------------------------------------------------

    @Test
    void getRecords_returnsRecordsInOrder() {
        enableStreamAndRegisterPartition(StreamViewType.KEYS_ONLY);

        streamManager.onWriteCommitted(walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("A")), partitionContext);
        streamManager.onWriteCommitted(walEntry(2L, OperationType.PUT_ITEM, "pk-2", sampleItem("B")), partitionContext);
        streamManager.onWriteCommitted(walEntry(3L, OperationType.PUT_ITEM, "pk-3", sampleItem("C")), partitionContext);

        String shardId = getShardId();
        ShardIterator it = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        List<StreamRecord> records = streamManager.getRecords(it, 10).getRecords();

        assertEquals(3, records.size());
        // Sequence numbers must be strictly ascending
        assertTrue(records.get(0).getSequenceNumber().compareTo(records.get(1).getSequenceNumber()) < 0);
        assertTrue(records.get(1).getSequenceNumber().compareTo(records.get(2).getSequenceNumber()) < 0);
    }

    // -------------------------------------------------------------------------
    // Shard split with lineage
    // -------------------------------------------------------------------------

    @Test
    void splitShard_createsChildShardsWithLineage() {
        String streamId = enableStreamAndRegisterPartition(StreamViewType.KEYS_ONLY);

        // Ensure parent shard exists
        streamManager.getOrCreateShard(PARTITION_ID);

        String childPartition1 = "partition-child-1";
        String childPartition2 = "partition-child-2";
        streamManager.splitShard(PARTITION_ID, childPartition1, childPartition2);

        // Trigger shard creation for children by writing to them
        PartitionContext ctx1 = new PartitionContext(childPartition1, "rg-1", "leader-1", Collections.emptyList());
        PartitionContext ctx2 = new PartitionContext(childPartition2, "rg-1", "leader-1", Collections.emptyList());

        WALEntry e1 = new WALEntry(2L, childPartition1, OperationType.PUT_ITEM, "pk-a", null,
                sampleItem("A"), System.currentTimeMillis(), "chk-2");
        WALEntry e2 = new WALEntry(3L, childPartition2, OperationType.PUT_ITEM, "pk-b", null,
                sampleItem("B"), System.currentTimeMillis(), "chk-3");

        streamManager.onWriteCommitted(e1, ctx1);
        streamManager.onWriteCommitted(e2, ctx2);

        StreamDescription desc = streamManager.describeStream(streamId);
        List<StreamShard> shards = desc.getShards();

        // Find child shards (those with a parentShardId)
        List<StreamShard> childShards = shards.stream()
                .filter(s -> s.getParentShardId() != null)
                .collect(java.util.stream.Collectors.toList());

        assertEquals(2, childShards.size(), "Expected 2 child shards after split");
        childShards.forEach(child ->
                assertNotNull(child.getParentShardId(), "Child shard must have parentShardId set"));
    }

    // -------------------------------------------------------------------------
    // TRIM_HORIZON iterator
    // -------------------------------------------------------------------------

    @Test
    void getShardIterator_TRIM_HORIZON_returnsFromBeginning() {
        enableStreamAndRegisterPartition(StreamViewType.KEYS_ONLY);

        streamManager.onWriteCommitted(walEntry(1L, OperationType.PUT_ITEM, "pk-1", sampleItem("A")), partitionContext);
        streamManager.onWriteCommitted(walEntry(2L, OperationType.PUT_ITEM, "pk-2", sampleItem("B")), partitionContext);

        String shardId = getShardId();
        ShardIterator it = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        List<StreamRecord> records = streamManager.getRecords(it, 10).getRecords();

        assertEquals(2, records.size(), "TRIM_HORIZON should return all records from the beginning");
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private String getShardId() {
        StreamDescription desc = streamManager.describeStream(
                streamManager.enableStream(TABLE_ID, null));
        return desc.getShards().get(0).getShardId();
    }

    private StreamRecord getFirstRecord() {
        String shardId = getShardId();
        ShardIterator it = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        List<StreamRecord> records = streamManager.getRecords(it, 10).getRecords();
        assertFalse(records.isEmpty(), "Expected at least one record");
        return records.get(0);
    }
}

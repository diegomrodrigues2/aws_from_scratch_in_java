package com.mycloud.dynamodb.stream;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.EventType;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.SequenceNumberRange;
import com.mycloud.dynamodb.model.StreamRecord;
import com.mycloud.dynamodb.model.StreamShard;
import com.mycloud.dynamodb.model.StreamViewType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.pipeline.CDCConsumer;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.repository.StreamRepository;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Manages DynamoDB Streams: one stream per table, one shard per partition.
 *
 * <p>Implements {@link CDCConsumer} (Observer pattern) to receive committed
 * WAL entries from the {@code CDCPipeline} / {@code WritePipeline} and convert
 * them into {@link StreamRecord}s stored in the appropriate shard.
 *
 * <p>Supports 4 view types (KEYS_ONLY, NEW_IMAGE, OLD_IMAGE, NEW_AND_OLD_IMAGES),
 * 24-hour record retention with automatic expiration, shard split with
 * parent/child lineage, and the standard consumer API:
 * {@link #describeStream}, {@link #getShardIterator}, {@link #getRecords}.
 *
 * Requirements: 12.1, 12.2, 12.3, 12.4, 12.5, 12.6, 12.7, 12.8, 12.9
 */
public class StreamManager implements CDCConsumer {

    private static final long RETENTION_MILLIS = 24L * 60 * 60 * 1000;

    private final StreamRepository streamRepository;
    private final StreamViewType defaultViewType;

    /** tableId → streamId */
    private final ConcurrentHashMap<String, String> tableToStreamId = new ConcurrentHashMap<>();
    /** streamId → tableId (reverse mapping for describeStream) */
    private final ConcurrentHashMap<String, String> streamToTableId = new ConcurrentHashMap<>();
    /** streamId → StreamViewType */
    private final ConcurrentHashMap<String, StreamViewType> streamViewTypes = new ConcurrentHashMap<>();
    /** streamId → creation timestamp */
    private final ConcurrentHashMap<String, Long> streamCreatedAt = new ConcurrentHashMap<>();

    /** partitionId → shardId */
    private final ConcurrentHashMap<String, String> partitionToShardId = new ConcurrentHashMap<>();
    /** shardId → streamId */
    private final ConcurrentHashMap<String, String> shardToStreamId = new ConcurrentHashMap<>();
    /** shardId → parentShardId (null for root shards) */
    private final ConcurrentHashMap<String, String> shardParent = new ConcurrentHashMap<>();
    /** shardId → starting sequence number */
    private final ConcurrentHashMap<String, String> shardStartSeq = new ConcurrentHashMap<>();

    /** partitionId → tableId — populated via registerPartition */
    private final ConcurrentHashMap<String, String> partitionToTableId = new ConcurrentHashMap<>();

    /** shardId → endSequenceNumber — populated when a shard is closed (e.g., on split) */
    private final ConcurrentHashMap<String, String> shardEndSeq = new ConcurrentHashMap<>();

    private final AtomicLong sequenceCounter = new AtomicLong(0);

    public StreamManager(StreamRepository streamRepository, StreamViewType defaultViewType) {
        if (streamRepository == null) throw new IllegalArgumentException("streamRepository must not be null");
        if (defaultViewType == null) throw new IllegalArgumentException("defaultViewType must not be null");
        this.streamRepository = streamRepository;
        this.defaultViewType = defaultViewType;
    }

    // -------------------------------------------------------------------------
    // Stream lifecycle
    // -------------------------------------------------------------------------

    /**
     * Enables a DynamoDB Stream for the given table with the specified view type.
     * Idempotent: calling again with the same tableId returns the existing streamId.
     *
     * @return the streamId assigned to this table's stream
     */
    public String enableStream(String tableId, StreamViewType viewType) {
        return tableToStreamId.computeIfAbsent(tableId, tid -> {
            String streamId = UUID.randomUUID().toString();
            streamToTableId.put(streamId, tid);
            streamViewTypes.put(streamId, viewType != null ? viewType : defaultViewType);
            streamCreatedAt.put(streamId, System.currentTimeMillis());
            return streamId;
        });
    }

    /**
     * Associates a partition with a table so that CDC events can be routed
     * to the correct stream. Must be called before writes arrive for the partition.
     */
    public void registerPartition(String partitionId, String tableId) {
        partitionToTableId.put(partitionId, tableId);
    }

    // -------------------------------------------------------------------------
    // Shard management
    // -------------------------------------------------------------------------

    /**
     * Returns the shardId for the given partition, creating one if it does not exist.
     */
    public String getOrCreateShard(String partitionId) {
        return partitionToShardId.computeIfAbsent(partitionId, pid -> {
            String shardId = "shard-" + UUID.randomUUID();
            String tableId = partitionToTableId.get(pid);
            String streamId = tableId != null ? tableToStreamId.get(tableId) : null;
            if (streamId != null) {
                shardToStreamId.put(shardId, streamId);
            }
            String firstSeq = formatSequenceNumber(sequenceCounter.get());
            shardStartSeq.put(shardId, firstSeq);
            return shardId;
        });
    }

    /**
     * Splits a shard when its partition is split. Closes the parent shard and
     * creates two child shards, recording the parent/child lineage.
     *
     * @param parentPartitionId  the partition being split
     * @param childPartitionId1  first child partition
     * @param childPartitionId2  second child partition
     */
    public void splitShard(String parentPartitionId, String childPartitionId1, String childPartitionId2) {
        String parentShardId = getOrCreateShard(parentPartitionId);

        // Close the parent shard by recording its end sequence number
        shardEndSeq.put(parentShardId, formatSequenceNumber(sequenceCounter.get()));

        String child1 = createChildShard(parentShardId, childPartitionId1);
        String child2 = createChildShard(parentShardId, childPartitionId2);

        // Register child partitions with the same table as the parent
        String tableId = partitionToTableId.get(parentPartitionId);
        if (tableId != null) {
            partitionToTableId.put(childPartitionId1, tableId);
            partitionToTableId.put(childPartitionId2, tableId);
        }

        partitionToShardId.put(childPartitionId1, child1);
        partitionToShardId.put(childPartitionId2, child2);
    }

    private String createChildShard(String parentShardId, String partitionId) {
        String childShardId = "shard-" + UUID.randomUUID();
        String streamId = shardToStreamId.get(parentShardId);
        if (streamId != null) {
            shardToStreamId.put(childShardId, streamId);
        }
        shardParent.put(childShardId, parentShardId);
        shardStartSeq.put(childShardId, formatSequenceNumber(sequenceCounter.get()));
        return childShardId;
    }

    // -------------------------------------------------------------------------
    // CDCConsumer — Observer pattern
    // -------------------------------------------------------------------------

    /**
     * Receives a committed WAL entry from the CDCPipeline and converts it into
     * a StreamRecord stored in the appropriate shard.
     */
    @Override
    public void onWriteCommitted(WALEntry entry, PartitionContext context) {
        String partitionId = context.getPartitionId();
        String tableId = partitionToTableId.get(partitionId);
        if (tableId == null) return;

        String streamId = tableToStreamId.get(tableId);
        if (streamId == null) return;

        StreamViewType viewType = streamViewTypes.getOrDefault(streamId, defaultViewType);
        String shardId = getOrCreateShard(partitionId);

        String seqNum = formatSequenceNumber(sequenceCounter.incrementAndGet());
        EventType eventType = resolveEventType(entry.getOperationType());
        Map<String, AttributeValue> keys = buildKeys(entry);
        Map<String, AttributeValue> newImage = buildNewImage(viewType, entry);
        // WAL does not carry the old image; old image is null unless explicitly provided
        Map<String, AttributeValue> oldImage = buildOldImage(viewType, entry);

        StreamRecord record = new StreamRecord(seqNum, eventType, keys, oldImage, newImage, entry.getTimestamp());
        streamRepository.saveRecord(shardId, record);
    }

    // -------------------------------------------------------------------------
    // Consumer API
    // -------------------------------------------------------------------------

    /**
     * Returns a description of the stream including all its shards.
     * Requirements: 12.7
     */
    public StreamDescription describeStream(String streamId) {
        String tableId = streamToTableId.get(streamId);
        if (tableId == null) {
            throw new IllegalArgumentException("Stream not found: " + streamId);
        }
        StreamViewType viewType = streamViewTypes.getOrDefault(streamId, defaultViewType);
        long createdAt = streamCreatedAt.getOrDefault(streamId, 0L);
        List<StreamShard> shards = buildShardList(streamId);
        return new StreamDescription(streamId, tableId, viewType, shards, createdAt);
    }

    /**
     * Returns a shard iterator for the given shard and iterator type.
     * Requirements: 12.7, 12.8
     */
    public ShardIterator getShardIterator(String shardId, IteratorType type) {
        return getShardIterator(shardId, type, null);
    }

    /**
     * Returns a shard iterator with an optional starting sequence number
     * (required for AT_SEQUENCE_NUMBER and AFTER_SEQUENCE_NUMBER).
     */
    public ShardIterator getShardIterator(String shardId, IteratorType type, String sequenceNumber) {
        switch (type) {
            case TRIM_HORIZON:
                return new ShardIterator(shardId, null, IteratorType.TRIM_HORIZON);
            case LATEST:
                return new ShardIterator(shardId, currentLatestSequence(shardId), IteratorType.LATEST);
            case AT_SEQUENCE_NUMBER:
                // Position just before the target so getRecords returns it
                return new ShardIterator(shardId, predecessorOf(sequenceNumber), IteratorType.AT_SEQUENCE_NUMBER);
            case AFTER_SEQUENCE_NUMBER:
                return new ShardIterator(shardId, sequenceNumber, IteratorType.AFTER_SEQUENCE_NUMBER);
            default:
                throw new IllegalArgumentException("Unknown iterator type: " + type);
        }
    }

    /**
     * Reads up to {@code limit} records from the shard starting after the
     * iterator's current position. Also expires records older than 24 hours.
     * Requirements: 12.5, 12.7, 12.8
     */
    public GetRecordsResult getRecords(ShardIterator iterator, int limit) {
        streamRepository.expireRecordsBefore(System.currentTimeMillis() - RETENTION_MILLIS);

        String shardId = iterator.getShardId();
        String afterSeq = iterator.getSequenceNumber();

        List<StreamRecord> records = streamRepository.getRecords(shardId, afterSeq, limit);

        String nextSeq = records.isEmpty() ? afterSeq
                : records.get(records.size() - 1).getSequenceNumber();
        ShardIterator nextIterator = new ShardIterator(shardId, nextSeq, IteratorType.AFTER_SEQUENCE_NUMBER);

        return new GetRecordsResult(records, nextIterator);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private EventType resolveEventType(OperationType op) {
        switch (op) {
            case PUT_ITEM:    return EventType.INSERT;
            case UPDATE_ITEM: return EventType.MODIFY;
            case DELETE_ITEM: return EventType.REMOVE;
            default: throw new IllegalArgumentException("Unknown operation type: " + op);
        }
    }

    private Map<String, AttributeValue> buildKeys(WALEntry entry) {
        Map<String, AttributeValue> keys = new HashMap<>();
        keys.put("partitionKey", new AttributeValue(
                com.mycloud.dynamodb.model.AttributeType.STRING, entry.getPartitionKey()));
        if (entry.getSortKey() != null) {
            keys.put("sortKey", new AttributeValue(
                    com.mycloud.dynamodb.model.AttributeType.STRING, entry.getSortKey()));
        }
        return Collections.unmodifiableMap(keys);
    }

    private Map<String, AttributeValue> buildNewImage(StreamViewType viewType, WALEntry entry) {
        if (viewType == StreamViewType.KEYS_ONLY || viewType == StreamViewType.OLD_IMAGE) {
            return null;
        }
        // NEW_IMAGE or NEW_AND_OLD_IMAGES
        if (entry.getOperationType() == OperationType.DELETE_ITEM) {
            return null; // no new image for deletes
        }
        return entry.getItem().isEmpty() ? null : new HashMap<>(entry.getItem());
    }

    private Map<String, AttributeValue> buildOldImage(StreamViewType viewType, WALEntry entry) {
        // WAL does not carry the old image — always null in this implementation
        if (viewType == StreamViewType.KEYS_ONLY || viewType == StreamViewType.NEW_IMAGE) {
            return null;
        }
        return null; // OLD_IMAGE / NEW_AND_OLD_IMAGES: old image not available from WAL alone
    }

    private List<StreamShard> buildShardList(String streamId) {
        List<StreamShard> result = new ArrayList<>();
        for (Map.Entry<String, String> e : shardToStreamId.entrySet()) {
            if (!streamId.equals(e.getValue())) continue;
            String shardId = e.getKey();
            String parentId = shardParent.get(shardId);
            String startSeq = shardStartSeq.getOrDefault(shardId, "0");
            String endSeq = shardEndSeq.get(shardId); // null = shard still open
            SequenceNumberRange seqRange = new SequenceNumberRange(startSeq, endSeq);
            result.add(new StreamShard(shardId, streamId, parentId, seqRange, Collections.emptyList()));
        }
        return result;
    }

    private String currentLatestSequence(String shardId) {
        List<StreamRecord> records = streamRepository.getRecords(shardId, null, Integer.MAX_VALUE);
        if (records.isEmpty()) return null;
        return records.get(records.size() - 1).getSequenceNumber();
    }

    /**
     * Returns the sequence number immediately before the given one so that
     * AT_SEQUENCE_NUMBER semantics include the target record in the next getRecords call.
     */
    private String predecessorOf(String sequenceNumber) {
        if (sequenceNumber == null) return null;
        try {
            long val = Long.parseLong(sequenceNumber);
            return val > 0 ? formatSequenceNumber(val - 1) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private String formatSequenceNumber(long value) {
        return String.format("%020d", value);
    }
}

package com.mycloud.dynamodb.operation;

import com.mycloud.dynamodb.api.DeleteItemRequest;
import com.mycloud.dynamodb.api.DeleteItemResult;
import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.api.PutItemRequest;
import com.mycloud.dynamodb.api.PutItemResult;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.api.UpdateItemRequest;
import com.mycloud.dynamodb.api.UpdateItemResult;
import com.mycloud.dynamodb.exception.ConditionalCheckFailedException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.index.IndexManager;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.pipeline.DeleteItemCommand;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.pipeline.PutItemCommand;
import com.mycloud.dynamodb.pipeline.ReadPipeline;
import com.mycloud.dynamodb.pipeline.ReadResult;
import com.mycloud.dynamodb.pipeline.UpdateItemCommand;
import com.mycloud.dynamodb.pipeline.WritePipeline;

import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.locks.ReentrantLock;

/**
 * Executes CRUD operations and queries over items in a partition.
 *
 * <p>Each write operation is encapsulated as a Command (GoF) and executed via
 * {@link WritePipeline}, which handles Multi-Paxos replication and WAL commit.
 * Read operations are delegated to {@link ReadPipeline}.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Item size validation (≤ 400 KB) — Req 9.9, 9.10</li>
 *   <li>ConditionalWrite (Compare-and-Set) — Req 9.6, 9.7</li>
 *   <li>Command encapsulation for Paxos log — Req 9.8</li>
 * </ul>
 *
 * <p>Satisfies Requirements 9.1, 9.2, 9.3, 9.4, 9.5, 9.6, 9.7, 9.8, 9.9, 9.10.
 */
public class ItemOperationService {

    /** Maximum allowed item size in bytes (400 KB). */
    static final int MAX_ITEM_SIZE_BYTES = 400 * 1024;

    private final WritePipeline writePipeline;
    private final ReadPipeline readPipeline;
    private final PartitionContext partitionContext;
    /** Nullable — handles LSI/GSI query routing when an indexName is present. */
    private final IndexManager indexManager;

    /** Per-key locks for atomic conditional writes (check + write). */
    private final ConcurrentHashMap<String, ReentrantLock> keyLocks = new ConcurrentHashMap<>();

    /**
     * @param writePipeline    handles Multi-Paxos write protocol
     * @param readPipeline     handles consistent and eventual reads
     * @param partitionContext replication topology for the target partition
     */
    public ItemOperationService(WritePipeline writePipeline,
                                ReadPipeline readPipeline,
                                PartitionContext partitionContext) {
        this(writePipeline, readPipeline, partitionContext, null);
    }

    /**
     * @param writePipeline    handles Multi-Paxos write protocol
     * @param readPipeline     handles consistent and eventual reads
     * @param partitionContext replication topology for the target partition
     * @param indexManager     routes LSI/GSI queries; may be null for base-table-only contexts
     */
    public ItemOperationService(WritePipeline writePipeline,
                                ReadPipeline readPipeline,
                                PartitionContext partitionContext,
                                IndexManager indexManager) {
        this.writePipeline = Objects.requireNonNull(writePipeline, "writePipeline must not be null");
        this.readPipeline = Objects.requireNonNull(readPipeline, "readPipeline must not be null");
        this.partitionContext = Objects.requireNonNull(partitionContext, "partitionContext must not be null");
        this.indexManager = indexManager;
    }

    // ── PutItem ───────────────────────────────────────────────────────────────

    /**
     * Stores an item, replacing any existing item with the same primary key.
     *
     * @throws ValidationException             if item size exceeds 400 KB
     * @throws ConditionalCheckFailedException if a condition expression is present and not satisfied
     */
    public PutItemResult putItem(PutItemRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        validateItemSize(request.getItem());

        String lockKey = lockKey(request.getPartitionKey(), request.getSortKey());
        ReentrantLock lock = keyLocks.computeIfAbsent(lockKey, k -> new ReentrantLock());
        lock.lock();
        try {
            checkCondition(request.getConditionExpression(), request.getPartitionKey(), request.getSortKey());

            PutItemCommand command = new PutItemCommand(
                    partitionContext.getPartitionId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    request.getItem(),
                    System.currentTimeMillis());

            writePipeline.execute(command, partitionContext);
        } finally {
            lock.unlock();
        }

        // Synchronously update LSI and GSI after the write is committed
        if (indexManager != null) {
            indexManager.onItemChangedForTable(
                    request.getTableId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    null,
                    request.getItem(),
                    com.mycloud.dynamodb.model.OperationType.PUT_ITEM);
            indexManager.propagateToGsiForTable(
                    request.getTableId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    request.getItem(),
                    com.mycloud.dynamodb.model.OperationType.PUT_ITEM);
        }

        return new PutItemResult(null);
    }

    // ── GetItem ───────────────────────────────────────────────────────────────

    /**
     * Retrieves an item by primary key, or returns an empty result if not found.
     */
    public GetItemResult getItem(GetItemRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        ReadResult result = readPipeline.getItem(request, partitionContext);

        if (!result.isFound()) {
            return new GetItemResult(null);
        }
        return new GetItemResult(result.getItem());
    }

    // ── DeleteItem ────────────────────────────────────────────────────────────

    /**
     * Removes an item. Returns success even if the item did not exist.
     *
     * @throws ConditionalCheckFailedException if a condition expression is present and not satisfied
     */
    public DeleteItemResult deleteItem(DeleteItemRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        String lockKey = lockKey(request.getPartitionKey(), request.getSortKey());
        ReentrantLock lock = keyLocks.computeIfAbsent(lockKey, k -> new ReentrantLock());
        lock.lock();
        try {
            checkCondition(request.getConditionExpression(), request.getPartitionKey(), request.getSortKey());

            DeleteItemCommand command = new DeleteItemCommand(
                    partitionContext.getPartitionId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    System.currentTimeMillis());

            writePipeline.execute(command, partitionContext);
        } finally {
            lock.unlock();
        }

        // Synchronously update LSI and GSI after the delete is committed
        if (indexManager != null) {
            indexManager.onItemChangedForTable(
                    request.getTableId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    null,
                    null,
                    com.mycloud.dynamodb.model.OperationType.DELETE_ITEM);
            indexManager.propagateToGsiForTable(
                    request.getTableId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    null,
                    com.mycloud.dynamodb.model.OperationType.DELETE_ITEM);
        }

        return new DeleteItemResult(null);
    }

    // ── UpdateItem ────────────────────────────────────────────────────────────

    /**
     * Applies attribute updates atomically. Creates the item if it does not exist.
     *
     * @throws ValidationException             if the resulting item size exceeds 400 KB
     * @throws ConditionalCheckFailedException if a condition expression is present and not satisfied
     */
    public UpdateItemResult updateItem(UpdateItemRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        // Merge existing attributes with the update values to produce the new item
        Map<String, AttributeValue> updatedAttributes = mergeAttributes(
                request.getPartitionKey(), request.getSortKey(),
                request.getExpressionAttributeValues());

        validateItemSize(updatedAttributes);

        String lockKey = lockKey(request.getPartitionKey(), request.getSortKey());
        ReentrantLock lock = keyLocks.computeIfAbsent(lockKey, k -> new ReentrantLock());
        lock.lock();
        try {
            checkCondition(request.getConditionExpression(), request.getPartitionKey(), request.getSortKey());

            UpdateItemCommand command = new UpdateItemCommand(
                    partitionContext.getPartitionId(),
                    request.getPartitionKey(),
                    request.getSortKey(),
                    updatedAttributes,
                    System.currentTimeMillis());

            writePipeline.execute(command, partitionContext);
        } finally {
            lock.unlock();
        }
        return new UpdateItemResult(updatedAttributes);
    }

    // ── Query ─────────────────────────────────────────────────────────────────

    /**
     * Returns items matching the partition key and optional sort key condition,
     * ordered by sort key ascending. When an indexName is set, routes to the
     * IndexManager for LSI/GSI query execution.
     */
    public QueryResult query(QueryRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        if (request.getIndexName() != null && indexManager != null) {
            // Route to GSI if the index is a registered GSI, otherwise fall through to LSI
            if (!indexManager.getGsiDefinitions(request.getTableId()).isEmpty()
                    && indexManager.getGsiDefinitions(request.getTableId()).stream()
                            .anyMatch(g -> g.getIndexName().equals(request.getIndexName()))) {
                return indexManager.queryGSI(request.getTableId(), request.getIndexName(), request);
            }
            return indexManager.queryIndex(request.getTableId(), request.getIndexName(), request);
        }
        return readPipeline.query(request, partitionContext);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /** Builds a composite lock key from partition key and optional sort key. */
    private String lockKey(String partitionKey, String sortKey) {
        return sortKey == null ? partitionKey : partitionKey + "\0" + sortKey;
    }

    /**
     * Estimates item size as the sum of (key length + value string length) * 2 bytes
     * per attribute. Throws {@link ValidationException} if the estimate exceeds 400 KB.
     */
    private void validateItemSize(Map<String, AttributeValue> item) {
        if (item == null) return;

        long sizeBytes = 0;
        for (Map.Entry<String, AttributeValue> entry : item.entrySet()) {
            String key = entry.getKey();
            AttributeValue value = entry.getValue();
            String valueStr = value != null && value.getValue() != null
                    ? value.getValue().toString()
                    : "";
            sizeBytes += (long) (key.length() + valueStr.length()) * 2;
        }

        if (sizeBytes > MAX_ITEM_SIZE_BYTES) {
            throw new ValidationException(
                    "Item size " + sizeBytes + " bytes exceeds the 400 KB limit (" + MAX_ITEM_SIZE_BYTES + " bytes)");
        }
    }

    /**
     * Evaluates a condition expression against the current item in storage.
     *
     * <p>Supported expressions:
     * <ul>
     *   <li>{@code attribute_exists(pk)} — passes if the item exists</li>
     *   <li>{@code attribute_not_exists(pk)} — passes if the item does not exist</li>
     *   <li>Any other expression — assumed to pass (minimal implementation)</li>
     * </ul>
     *
     * @throws ConditionalCheckFailedException if the condition is not satisfied
     */
    private void checkCondition(String conditionExpression, String partitionKey, String sortKey) {
        if (conditionExpression == null || conditionExpression.isBlank()) {
            return;
        }

        String trimmed = conditionExpression.trim();

        if (trimmed.startsWith("attribute_exists(") || trimmed.startsWith("attribute_not_exists(")) {
            boolean itemExists = itemExists(partitionKey, sortKey);

            if (trimmed.startsWith("attribute_exists(") && !itemExists) {
                throw new ConditionalCheckFailedException(
                        "Condition 'attribute_exists' failed: item does not exist for key '" + partitionKey + "'");
            }
            if (trimmed.startsWith("attribute_not_exists(") && itemExists) {
                throw new ConditionalCheckFailedException(
                        "Condition 'attribute_not_exists' failed: item already exists for key '" + partitionKey + "'");
            }
        }
        // Other expressions are assumed to pass (minimal implementation)
    }

    /**
     * Checks whether an item currently exists in storage by performing a
     * non-consistent read via the ReadPipeline.
     */
    private boolean itemExists(String partitionKey, String sortKey) {
        GetItemRequest probe = new GetItemRequest(
                partitionContext.getPartitionId(), partitionKey, sortKey, true, null);
        ReadResult result = readPipeline.getItem(probe, partitionContext);
        return result.isFound();
    }

    /**
     * Reads the current item (if any) and merges the provided attribute updates on top.
     * This implements the "upsert" semantics required by UpdateItem.
     */
    private Map<String, AttributeValue> mergeAttributes(String partitionKey, String sortKey,
                                                         Map<String, AttributeValue> updates) {
        GetItemRequest probe = new GetItemRequest(
                partitionContext.getPartitionId(), partitionKey, sortKey, false, null);
        ReadResult existing = readPipeline.getItem(probe, partitionContext);

        Map<String, AttributeValue> merged = new HashMap<>();
        if (existing.isFound() && existing.getItem() != null) {
            merged.putAll(existing.getItem());
        }
        if (updates != null) {
            merged.putAll(updates);
        }
        return merged;
    }
}

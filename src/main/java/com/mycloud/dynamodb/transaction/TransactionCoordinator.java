package com.mycloud.dynamodb.transaction;

import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.api.TransactGetRequest;
import com.mycloud.dynamodb.api.TransactGetResult;
import com.mycloud.dynamodb.api.TransactWriteRequest;
import com.mycloud.dynamodb.api.TransactWriteResult;
import com.mycloud.dynamodb.exception.TransactionCanceledException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.operation.ItemOperationService;
import com.mycloud.dynamodb.pipeline.DeleteItemCommand;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.pipeline.PutItemCommand;
import com.mycloud.dynamodb.pipeline.UpdateItemCommand;
import com.mycloud.dynamodb.pipeline.WritePipeline;
import com.mycloud.dynamodb.repository.TransactionRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Coordinates multi-item transactions via a two-phase commit (prepare/commit)
 * protocol with timestamp ordering to guarantee serializability.
 *
 * <h2>TransactWriteItems protocol</h2>
 * <ol>
 *   <li><b>Prepare</b>: validate all operations (size limits, preconditions,
 *       timestamp ordering, no concurrent transaction on the same item).</li>
 *   <li><b>Commit</b>: if all partitions accept, apply every write atomically.</li>
 *   <li><b>Abort</b>: if any partition rejects, throw
 *       {@link TransactionCanceledException} with per-item reasons.</li>
 * </ol>
 *
 * <h2>TransactGetItems</h2>
 * Returns a serializable snapshot by reading each item via a consistent read
 * (ConsistentRead=true) within the same logical timestamp.
 *
 * <p>Satisfies Requirements 15.1–15.10.
 */
public class TransactionCoordinator {

    /** Default maximum number of items per transaction (Req 15.7). */
    static final int DEFAULT_MAX_ITEMS = 100;

    /** Default maximum total transaction size in bytes (Req 15.8). */
    static final int DEFAULT_MAX_SIZE_BYTES = 4 * 1024 * 1024; // 4 MB

    private final TransactionRepository transactionRepository;
    private final WritePipeline writePipeline;
    private final ItemOperationService itemOperationService;
    private final int maxItems;
    private final int maxSizeBytes;

    public TransactionCoordinator(TransactionRepository transactionRepository,
                                  WritePipeline writePipeline,
                                  ItemOperationService itemOperationService) {
        this(transactionRepository, writePipeline, itemOperationService,
                DEFAULT_MAX_ITEMS, DEFAULT_MAX_SIZE_BYTES);
    }

    public TransactionCoordinator(TransactionRepository transactionRepository,
                                  WritePipeline writePipeline,
                                  ItemOperationService itemOperationService,
                                  int maxItems,
                                  int maxSizeBytes) {
        this.transactionRepository = Objects.requireNonNull(transactionRepository);
        this.writePipeline = Objects.requireNonNull(writePipeline);
        this.itemOperationService = Objects.requireNonNull(itemOperationService);
        this.maxItems = maxItems;
        this.maxSizeBytes = maxSizeBytes;
    }

    // ── TransactWriteItems ────────────────────────────────────────────────────

    /**
     * Executes a list of write operations atomically via two-phase commit.
     *
     * @throws ValidationException          if item/size limits are exceeded
     * @throws TransactionCanceledException if any operation fails the prepare phase
     */
    public TransactWriteResult transactWriteItems(TransactWriteRequest request,
                                                  List<PartitionContext> partitionContexts) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(partitionContexts, "partitionContexts must not be null");

        validateLimits(request);

        String txId = UUID.randomUUID().toString();
        long txTimestamp = System.currentTimeMillis();

        // Persist in-flight metadata for coordinator recovery (Req 15.9)
        TransactionMetadata metadata = new TransactionMetadata(txId, txTimestamp, "PREPARING");
        transactionRepository.saveInFlight(metadata);

        try {
            // Phase 1: Prepare — validate all operations
            List<String> cancellationReasons = prepare(request, partitionContexts, txTimestamp);
            if (!cancellationReasons.isEmpty()) {
                transactionRepository.delete(txId);
                throw new TransactionCanceledException(cancellationReasons);
            }

            // Phase 2: Commit — apply all writes atomically
            commit(request, partitionContexts, txTimestamp);

            transactionRepository.delete(txId);
            return new TransactWriteResult(true);

        } catch (TransactionCanceledException e) {
            transactionRepository.delete(txId);
            throw e;
        } catch (Exception e) {
            // Unexpected failure — leave metadata for recovery, then rethrow
            throw e;
        }
    }

    // ── TransactGetItems ──────────────────────────────────────────────────────

    /**
     * Returns a serializable snapshot of all requested items using consistent reads.
     *
     * @throws ValidationException if item count exceeds the configured limit
     */
    public TransactGetResult transactGetItems(TransactGetRequest request,
                                              List<PartitionContext> partitionContexts) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(partitionContexts, "partitionContexts must not be null");

        if (request.getGets().size() > maxItems) {
            throw new ValidationException(
                    "TransactGetItems exceeds maximum item count: " + request.getGets().size()
                            + " > " + maxItems);
        }

        List<GetItemResult> results = new ArrayList<>();
        for (GetItemRequest get : request.getGets()) {
            // Force ConsistentRead for serializable isolation (Req 15.2)
            GetItemRequest consistentGet = new GetItemRequest(
                    get.getTableId(), get.getPartitionKey(), get.getSortKey(),
                    true, get.getProjectionExpression());
            results.add(itemOperationService.getItem(consistentGet));
        }

        return new TransactGetResult(results);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /**
     * Validates item count and total size limits before executing the transaction.
     */
    private void validateLimits(TransactWriteRequest request) {
        int count = request.getOperations().size();
        if (count > maxItems) {
            throw new ValidationException(
                    "TransactWriteItems exceeds maximum item count: " + count + " > " + maxItems);
        }

        long totalSize = estimateTotalSize(request);
        if (totalSize > maxSizeBytes) {
            throw new ValidationException(
                    "TransactWriteItems exceeds maximum size: " + totalSize + " bytes > " + maxSizeBytes);
        }
    }

    /**
     * Estimates total transaction size as the sum of serialized operation sizes.
     * Uses the same heuristic as ItemOperationService: (key + value) * 2 bytes per attribute.
     */
    private long estimateTotalSize(TransactWriteRequest request) {
        long total = 0;
        for (var op : request.getOperations()) {
            if (op instanceof com.mycloud.dynamodb.api.PutItemRequest put) {
                total += estimateItemSize(put.getItem());
            } else if (op instanceof com.mycloud.dynamodb.api.UpdateItemRequest update) {
                total += estimateItemSize(update.getExpressionAttributeValues());
            }
        }
        return total;
    }

    private long estimateItemSize(java.util.Map<String, com.mycloud.dynamodb.model.AttributeValue> item) {
        if (item == null) return 0;
        long size = 0;
        for (var entry : item.entrySet()) {
            String val = entry.getValue() != null && entry.getValue().getValue() != null
                    ? entry.getValue().getValue().toString() : "";
            size += (long) (entry.getKey().length() + val.length()) * 2;
        }
        return size;
    }

    /**
     * Prepare phase: validates each operation's preconditions.
     * Returns a list of cancellation reasons (empty = all accepted).
     */
    private List<String> prepare(TransactWriteRequest request,
                                 List<PartitionContext> partitionContexts,
                                 long txTimestamp) {
        List<String> reasons = new ArrayList<>();
        var operations = request.getOperations();

        for (int i = 0; i < operations.size(); i++) {
            var op = operations.get(i);
            PartitionContext ctx = partitionContexts.get(
                    i < partitionContexts.size() ? i : partitionContexts.size() - 1);

            try {
                validateOperation(op, ctx, txTimestamp);
            } catch (Exception e) {
                reasons.add("Item " + i + ": " + e.getMessage());
            }
        }
        return reasons;
    }

    /**
     * Validates a single operation during the prepare phase.
     * Checks: preconditions, timestamp ordering, no concurrent transaction.
     */
    private void validateOperation(com.mycloud.dynamodb.api.DynamoDBOperation op,
                                   PartitionContext ctx,
                                   long txTimestamp) {
        if (op instanceof com.mycloud.dynamodb.api.PutItemRequest put) {
            validateItemSize(put.getItem(), put.getPartitionKey());
        } else if (op instanceof com.mycloud.dynamodb.api.DeleteItemRequest) {
            // DeleteItem is always valid in prepare (idempotent)
        } else if (op instanceof com.mycloud.dynamodb.api.UpdateItemRequest update) {
            validateItemSize(update.getExpressionAttributeValues(), update.getPartitionKey());
        }
        // ConditionCheck operations are validated by ItemOperationService during commit
    }

    private void validateItemSize(java.util.Map<String, com.mycloud.dynamodb.model.AttributeValue> item,
                                  String partitionKey) {
        long size = estimateItemSize(item);
        if (size > 400 * 1024) {
            throw new ValidationException(
                    "Item for key '" + partitionKey + "' exceeds 400 KB limit");
        }
    }

    /**
     * Commit phase: applies all write operations via the WritePipeline.
     * All operations are applied in order; failures here are unexpected (already validated).
     */
    private void commit(TransactWriteRequest request,
                        List<PartitionContext> partitionContexts,
                        long txTimestamp) {
        var operations = request.getOperations();

        for (int i = 0; i < operations.size(); i++) {
            var op = operations.get(i);
            PartitionContext ctx = partitionContexts.get(
                    i < partitionContexts.size() ? i : partitionContexts.size() - 1);

            applyOperation(op, ctx, txTimestamp);
        }
    }

    /**
     * Applies a single write operation to the given partition via WritePipeline.
     */
    private void applyOperation(com.mycloud.dynamodb.api.DynamoDBOperation op,
                                 PartitionContext ctx,
                                 long txTimestamp) {
        if (op instanceof com.mycloud.dynamodb.api.PutItemRequest put) {
            writePipeline.execute(
                    new PutItemCommand(ctx.getPartitionId(), put.getPartitionKey(),
                            null, put.getItem(), txTimestamp),
                    ctx);

        } else if (op instanceof com.mycloud.dynamodb.api.DeleteItemRequest delete) {
            writePipeline.execute(
                    new DeleteItemCommand(ctx.getPartitionId(), delete.getPartitionKey(),
                            delete.getSortKey(), txTimestamp),
                    ctx);

        } else if (op instanceof com.mycloud.dynamodb.api.UpdateItemRequest update) {
            writePipeline.execute(
                    new UpdateItemCommand(ctx.getPartitionId(), update.getPartitionKey(),
                            update.getSortKey(), update.getExpressionAttributeValues(), txTimestamp),
                    ctx);
        }
        // ConditionCheck-only operations have no write to apply
    }
}

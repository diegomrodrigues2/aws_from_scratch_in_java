package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.model.WALEntry;

/**
 * Functional interface for Change Data Capture consumers.
 * Implementations are notified after a write is successfully committed
 * (quorum reached and applied to the leader's storage engine).
 *
 * <p>Typical consumers: {@code CDCPipeline} (for GSI propagation and DynamoDB Streams).
 */
@FunctionalInterface
public interface CDCConsumer {

    /**
     * Called after a write has been committed to quorum and applied locally.
     *
     * @param entry   the committed WAL entry
     * @param context the partition context in which the write occurred
     */
    void onWriteCommitted(WALEntry entry, PartitionContext context);
}

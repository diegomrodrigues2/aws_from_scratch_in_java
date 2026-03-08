package com.mycloud.dynamodb.cdc;

import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.pipeline.CDCConsumer;
import com.mycloud.dynamodb.pipeline.PartitionContext;

import java.util.concurrent.CopyOnWriteArrayList;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Aggregates CDC consumers (GSI updaters, StreamManager) and fans out
 * committed WAL entries to each of them.
 *
 * <p>Implements {@link CDCConsumer} so it can be registered directly with
 * {@code WritePipeline} as a single observer, while internally dispatching
 * to all registered downstream consumers.
 *
 * <p>Propagation is synchronous: each consumer is called in registration
 * order. A failure in one consumer is logged and isolated so that remaining
 * consumers are still notified.
 */
public class CDCPipeline implements CDCConsumer {

    private static final Logger LOGGER = Logger.getLogger(CDCPipeline.class.getName());

    private final CopyOnWriteArrayList<CDCConsumer> consumers = new CopyOnWriteArrayList<>();

    public CDCPipeline() {}

    /**
     * Registers a downstream consumer (e.g. a GSI updater or StreamManager).
     *
     * @param consumer the consumer to register; must not be null
     */
    public void registerConsumer(CDCConsumer consumer) {
        if (consumer == null) {
            throw new IllegalArgumentException("consumer must not be null");
        }
        consumers.add(consumer);
    }

    /**
     * Called by {@code WritePipeline} after a write is committed to quorum.
     * Propagates the change to every registered consumer, isolating failures.
     *
     * @param entry   the committed WAL entry
     * @param context the partition context in which the write occurred
     */
    @Override
    public void onWriteCommitted(WALEntry entry, PartitionContext context) {
        for (CDCConsumer consumer : consumers) {
            try {
                consumer.onWriteCommitted(entry, context);
            } catch (Exception e) {
                LOGGER.log(Level.SEVERE,
                        "CDC consumer failed for entry lsn=" + entry.getLsn()
                                + " partition=" + entry.getPartitionId(),
                        e);
            }
        }
    }
}

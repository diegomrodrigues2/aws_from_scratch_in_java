package com.mycloud.vpc.data;

/**
 * Handler interface for the Chain of Responsibility pattern.
 * Each handler processes one aspect of a packet and decides whether to pass to the next.
 *
 * <p>Requirements: 9.1, 9.2
 */
public interface PipelineHandler {

    /** Name of this handler for logging and metrics. */
    String name();

    /**
     * Processes the packet context.
     *
     * @return true if the pipeline should continue, false if the packet was rejected or consumed
     */
    boolean handle(PacketContext ctx);

    /** Sets the next handler in the chain. */
    void setNext(PipelineHandler next);

    /** Returns the next handler, or null if this is the last. */
    PipelineHandler getNext();
}

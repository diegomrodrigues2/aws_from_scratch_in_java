package com.mycloud.vpc.data;

/**
 * Base class for {@link PipelineHandler} implementations.
 * Manages the next-handler reference so concrete handlers only implement
 * {@link #name()} and {@link #handle(PacketContext)}.
 */
public abstract class AbstractPipelineHandler implements PipelineHandler {

    private PipelineHandler next;

    @Override
    public void setNext(PipelineHandler next) {
        this.next = next;
    }

    @Override
    public PipelineHandler getNext() {
        return next;
    }
}

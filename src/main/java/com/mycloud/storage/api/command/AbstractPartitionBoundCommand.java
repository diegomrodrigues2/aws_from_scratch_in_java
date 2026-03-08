package com.mycloud.storage.api.command;

import com.mycloud.storage.operation.PartitionContext;

public abstract class AbstractPartitionBoundCommand<R> implements PartitionBoundCommand<R> {

    protected PartitionContext partitionContext;

    @Override
    public void bindPartitionContext(PartitionContext context) {
        this.partitionContext = context;
    }

    protected PartitionContext requirePartitionContext() {
        if (partitionContext == null) {
            throw new IllegalStateException("PartitionContext has not been bound");
        }
        return partitionContext;
    }
}

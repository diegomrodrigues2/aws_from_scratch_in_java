package com.mycloud.storage.api.command;

import com.mycloud.storage.operation.PartitionContext;

public interface PartitionBoundCommand<R> extends StorageCommand<R> {
    void bindPartitionContext(PartitionContext context);
}

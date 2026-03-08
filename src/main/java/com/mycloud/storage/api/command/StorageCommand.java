package com.mycloud.storage.api.command;

public interface StorageCommand<R> {
    String operationName();

    String bucketName();

    default String objectKey() {
        return null;
    }

    default boolean isWriteOperation() {
        return false;
    }

    R execute();
}

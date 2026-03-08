package com.mycloud.storage.api.command;

abstract class StorageCommandAdapter<R> implements StorageCommand<R> {
    @Override
    public String objectKey() {
        return null;
    }

    @Override
    public boolean isWriteOperation() {
        return false;
    }
}

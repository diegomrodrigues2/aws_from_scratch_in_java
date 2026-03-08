package com.mycloud.storage.dataplane;

public final class GrpcStorageNodeAdapterFactory implements StorageNodeAdapterFactory {
    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        return new GrpcStorageNodeAdapter();
    }
}

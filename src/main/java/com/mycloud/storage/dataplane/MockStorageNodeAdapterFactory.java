package com.mycloud.storage.dataplane;

public final class MockStorageNodeAdapterFactory implements StorageNodeAdapterFactory {
    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        MockStorageNodeAdapter adapter = new MockStorageNodeAdapter();
        adapter.setFailureMode(config.failureMode());
        return adapter;
    }
}

package com.mycloud.storage.dataplane;

public interface StorageNodeAdapterFactory {
    StorageNodeAdapter create(StorageNodeConfig config);
}

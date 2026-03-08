package com.mycloud.storage.metadata;

public interface PartitionMapObserver {
    void onPartitionMapChanged(PartitionMapChangeEvent event);
}

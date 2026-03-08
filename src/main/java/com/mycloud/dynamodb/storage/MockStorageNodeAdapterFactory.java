package com.mycloud.dynamodb.storage;

/**
 * Test {@link StorageNodeAdapterFactory} that creates in-memory mock adapters.
 *
 * <p>Returns a {@link MockStorageNodeAdapter} configured from the provided
 * {@link StorageNodeConfig}. No external processes or containers are required.
 */
public class MockStorageNodeAdapterFactory implements StorageNodeAdapterFactory {

    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        String nodeId = config.getNodeId() != null ? config.getNodeId() : "mock-node";
        String az = config.getAvailabilityZone() != null ? config.getAvailabilityZone() : "mock-az";
        return new MockStorageNodeAdapter(nodeId, az);
    }
}

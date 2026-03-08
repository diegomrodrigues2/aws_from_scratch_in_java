package com.mycloud.dynamodb.storage;

/**
 * Production {@link StorageNodeAdapterFactory} that creates gRPC-backed adapters.
 *
 * <p>The concrete {@code GrpcStorageNodeAdapter} is implemented in task 5.4.
 * Until then, this factory throws {@link UnsupportedOperationException}.
 */
public class GrpcStorageNodeAdapterFactory implements StorageNodeAdapterFactory {

    @Override
    public StorageNodeAdapter create(StorageNodeConfig config) {
        return new GrpcStorageNodeAdapter(config);
    }
}

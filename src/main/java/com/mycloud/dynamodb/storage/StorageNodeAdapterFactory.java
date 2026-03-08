package com.mycloud.dynamodb.storage;

/**
 * Abstract Factory (GoF) for creating {@link StorageNodeAdapter} instances.
 *
 * <p>Concrete factories:
 * <ul>
 *   <li>{@link GrpcStorageNodeAdapterFactory} — production (gRPC transport)</li>
 *   <li>{@link MockStorageNodeAdapterFactory} — tests (in-memory simulation)</li>
 * </ul>
 *
 * <p>Satisfies Requirements 6.9, 16.1.
 */
public interface StorageNodeAdapterFactory {

    /**
     * Creates a {@link StorageNodeAdapter} configured for the given node.
     *
     * @param config node connection and identity configuration
     * @return a ready-to-use adapter
     */
    StorageNodeAdapter create(StorageNodeConfig config);
}

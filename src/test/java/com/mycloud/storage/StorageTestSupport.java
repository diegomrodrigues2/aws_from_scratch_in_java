package com.mycloud.storage;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.storage.api.CreateBucketRequest;
import com.mycloud.storage.api.PutBucketVersioningRequest;
import com.mycloud.storage.dataplane.MockStorageNodeAdapterFactory;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.enums.VersioningState;
import com.mycloud.storage.operation.PartitionContext;

public final class StorageTestSupport {

    private StorageTestSupport() {}

    public static StorageServiceContext createContext() {
        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        ServiceRegistry serviceRegistry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        RouteTable routeTable = new RouteTable(new InMemoryRouteConfigRepository());
        return StorageServiceFactory.create(new StorageServiceConfig(
                lockManager,
                serviceRegistry,
                null,
                metricsCollector,
                new MockStorageNodeAdapterFactory(),
                routeTable
        ));
    }

    public static BucketDirectoryEntry createBucket(StorageServiceContext context, String bucketName) {
        context.storageApi().createBucket(new CreateBucketRequest(bucketName, "tenant-a", "sa-east-1"));
        return context.bucketDirectory().headBucket(bucketName);
    }

    public static void enableVersioning(StorageServiceContext context, String bucketName) {
        context.storageApi().putBucketVersioning(new PutBucketVersioningRequest(bucketName, VersioningState.ENABLED));
    }

    public static PartitionContext partitionContext(StorageServiceContext context, String bucketName, String objectKey) {
        BucketDirectoryEntry bucket = context.bucketDirectory().requireActiveBucket(bucketName);
        return PartitionContext.fromPartition(context.metadataService().lookupPartition(bucket.bucketId(), objectKey));
    }
}

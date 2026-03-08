package com.mycloud.storage;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.storage.api.StorageAPI;
import com.mycloud.storage.api.filter.StorageAdmissionFilter;
import com.mycloud.storage.async.changelog.ChangeLog;
import com.mycloud.storage.async.gc.GarbageCollector;
import com.mycloud.storage.async.lifecycle.AgeBasedStrategy;
import com.mycloud.storage.async.lifecycle.LifecycleEvaluator;
import com.mycloud.storage.async.lifecycle.SizeBasedStrategy;
import com.mycloud.storage.async.lifecycle.TagBasedStrategy;
import com.mycloud.storage.async.replication.ReplicationWorker;
import com.mycloud.storage.async.scrubber.Scrubber;
import com.mycloud.storage.autoadmin.AutoAdmin;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.dataplane.MockStorageNodeAdapterFactory;
import com.mycloud.storage.dataplane.StorageNodeAdapterFactory;
import com.mycloud.storage.dataplane.StorageNodeManager;
import com.mycloud.storage.election.LeaderElectionService;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.metadata.MultipartService;
import com.mycloud.storage.metadata.ObjectOperationService;
import com.mycloud.storage.metadata.VersioningService;
import com.mycloud.storage.repository.inmemory.InMemoryBucketDirectoryRepository;
import com.mycloud.storage.repository.inmemory.InMemoryChangeLogRepository;
import com.mycloud.storage.repository.inmemory.InMemoryLifecycleRuleRepository;
import com.mycloud.storage.repository.inmemory.InMemoryMetadataPartitionRepository;
import com.mycloud.storage.repository.inmemory.InMemoryMultipartPartRepository;
import com.mycloud.storage.repository.inmemory.InMemoryMultipartUploadRepository;
import com.mycloud.storage.repository.inmemory.InMemoryObjectHeadRepository;
import com.mycloud.storage.repository.inmemory.InMemoryObjectVersionRepository;
import com.mycloud.storage.repository.inmemory.InMemoryReplicationRuleRepository;
import com.mycloud.storage.routing.RequestRouter;

import java.util.List;
import java.util.Objects;

/**
 * Factory that wires the storage module in the same style as the other platform services.
 */
public final class StorageServiceFactory {

    private StorageServiceFactory() {}

    public static StorageServiceContext create(StorageServiceConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        LockManager lockManager = Objects.requireNonNull(config.lockManager(), "lockManager must not be null");
        ServiceRegistry serviceRegistry = Objects.requireNonNull(config.serviceRegistry(), "serviceRegistry must not be null");
        MetricsCollector metricsCollector = config.metricsCollector() != null
                ? config.metricsCollector()
                : new MetricsCollector(new InMemoryMetricsRepository());
        StorageNodeAdapterFactory adapterFactory = config.storageNodeAdapterFactory() != null
                ? config.storageNodeAdapterFactory()
                : new MockStorageNodeAdapterFactory();

        var bucketDirectoryRepository = new InMemoryBucketDirectoryRepository();
        var objectHeadRepository = new InMemoryObjectHeadRepository();
        var objectVersionRepository = new InMemoryObjectVersionRepository();
        var multipartUploadRepository = new InMemoryMultipartUploadRepository();
        var multipartPartRepository = new InMemoryMultipartPartRepository();
        var metadataPartitionRepository = new InMemoryMetadataPartitionRepository();
        var changeLogRepository = new InMemoryChangeLogRepository();
        var lifecycleRuleRepository = new InMemoryLifecycleRuleRepository();
        var replicationRuleRepository = new InMemoryReplicationRuleRepository();

        var metadataService = new MetadataService(metadataPartitionRepository, serviceRegistry);
        var storageNodeManager = new StorageNodeManager(adapterFactory, serviceRegistry);
        var bucketDirectory = new BucketDirectory(
                bucketDirectoryRepository,
                lifecycleRuleRepository,
                replicationRuleRepository,
                objectHeadRepository,
                multipartUploadRepository,
                metadataService
        );
        var leaderElectionService = new LeaderElectionService(metadataService, lockManager);
        var versioningService = new VersioningService(objectVersionRepository);
        var changeLog = new ChangeLog(changeLogRepository);
        var objectOperationService = new ObjectOperationService(
                bucketDirectory,
                metadataService,
                versioningService,
                objectHeadRepository,
                objectVersionRepository,
                storageNodeManager,
                changeLog
        );
        var multipartService = new MultipartService(
                bucketDirectory,
                metadataService,
                versioningService,
                objectOperationService,
                multipartUploadRepository,
                multipartPartRepository,
                storageNodeManager
        );
        var requestRouter = new RequestRouter(bucketDirectory, metadataService, config.pep());
        var lifecycleEvaluator = new LifecycleEvaluator(
                bucketDirectory,
                metadataService,
                objectOperationService,
                versioningService,
                objectHeadRepository,
                objectVersionRepository,
                lifecycleRuleRepository,
                List.of(new AgeBasedStrategy(), new SizeBasedStrategy(), new TagBasedStrategy()),
                metricsCollector
        );
        var replicationWorker = new ReplicationWorker(
                bucketDirectory,
                metadataService,
                objectOperationService,
                objectVersionRepository,
                replicationRuleRepository,
                metricsCollector
        );
        var garbageCollector = new GarbageCollector(
                metadataService,
                objectVersionRepository,
                multipartUploadRepository,
                multipartPartRepository,
                storageNodeManager,
                metricsCollector
        );
        var scrubber = new Scrubber(storageNodeManager, metricsCollector);
        var autoAdmin = new AutoAdmin(metadataService, storageNodeManager, metricsCollector);
        var admissionFilter = new StorageAdmissionFilter();
        var storageApi = new StorageAPI(
                bucketDirectory,
                objectOperationService,
                multipartService,
                requestRouter,
                metricsCollector
        );

        changeLog.registerConsumer(lifecycleEvaluator);
        changeLog.registerConsumer(replicationWorker);
        changeLog.registerConsumer(garbageCollector);

        registerRoutes(config);

        return new StorageServiceContext(
                bucketDirectory,
                metadataService,
                storageNodeManager,
                leaderElectionService,
                versioningService,
                objectOperationService,
                multipartService,
                requestRouter,
                changeLog,
                lifecycleEvaluator,
                replicationWorker,
                garbageCollector,
                scrubber,
                autoAdmin,
                storageApi,
                admissionFilter,
                bucketDirectoryRepository,
                objectHeadRepository,
                objectVersionRepository,
                multipartUploadRepository,
                multipartPartRepository,
                metadataPartitionRepository,
                changeLogRepository
        );
    }

    private static void registerRoutes(StorageServiceConfig config) {
        if (config.routeTable() == null) {
            return;
        }
        config.routeTable().register(new RouteConfig("/storage/buckets", "*", "storage-api", null, null));
        config.routeTable().register(new RouteConfig("/storage/objects", "*", "storage-api", null, null));
        config.routeTable().register(new RouteConfig("/storage/multipart", "*", "storage-api", null, null));
    }
}

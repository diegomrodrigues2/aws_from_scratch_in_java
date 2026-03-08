package com.mycloud.storage.routing;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.storage.exception.StorageException;
import com.mycloud.storage.api.ListObjectsV2Command;
import com.mycloud.storage.api.command.PartitionBoundCommand;
import com.mycloud.storage.api.command.StorageCommand;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.metadata.PartitionInfo;
import com.mycloud.storage.metadata.PartitionMapChangeEvent;
import com.mycloud.storage.metadata.PartitionMapObserver;
import com.mycloud.storage.operation.PartitionContext;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

public final class RequestRouter implements PartitionMapObserver {

    private final BucketDirectory bucketDirectory;
    private final MetadataService metadataService;
    private final PolicyEnforcementPoint pep;
    private final PartitionMapCache cache = new PartitionMapCache();
    private final ScheduledExecutorService refreshScheduler;

    public RequestRouter(BucketDirectory bucketDirectory,
                         MetadataService metadataService,
                         PolicyEnforcementPoint pep) {
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.pep = pep;
        this.metadataService.registerObserver(this);
        this.refreshScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread thread = new Thread(r, "storage-request-router-refresh");
            thread.setDaemon(true);
            return thread;
        });
        this.refreshScheduler.scheduleAtFixedRate(this::evictStaleEntries, 30, 30, TimeUnit.SECONDS);
    }

    public <T> OperationResult<T> route(StorageCommand<T> command) {
        Objects.requireNonNull(command, "command must not be null");
        enforceIam(command);
        if (command instanceof PartitionBoundCommand<T> partitionBoundCommand && command.objectKey() != null) {
            String bucketId = bucketDirectory.requireActiveBucket(command.bucketName()).bucketId();
            PartitionInfo partitionInfo = resolvePartition(bucketId, command.objectKey());
            partitionBoundCommand.bindPartitionContext(PartitionContext.fromPartition(partitionInfo));
        }
        return OperationResult.success(command.execute());
    }

    public com.mycloud.storage.model.ListObjectsV2Response routeList(ListObjectsV2Command command,
                                                                     java.util.function.Function<ListObjectsV2Command, com.mycloud.storage.model.ListObjectsV2Response> executor) {
        Objects.requireNonNull(command, "command must not be null");
        Objects.requireNonNull(executor, "executor must not be null");
        enforceIam(command.bucketName());
        String bucketId = bucketDirectory.requireActiveBucket(command.bucketName()).bucketId();
        for (PartitionInfo partitionInfo : metadataService.resolvePartitionsForPrefix(bucketId, command.prefix())) {
            cache.put(bucketId + "|" + partitionInfo.rangeStart(), partitionInfo, metadataService.getVersion(bucketId));
        }
        return executor.apply(command);
    }

    @Override
    public void onPartitionMapChanged(PartitionMapChangeEvent event) {
        cache.invalidateBucket(event.bucketId());
    }

    private PartitionInfo resolvePartition(String bucketId, String objectKey) {
        String cacheKey = bucketId + "|" + objectKey;
        PartitionInfo cached = cache.get(cacheKey);
        if (cached != null) {
            return cached;
        }
        PartitionInfo partitionInfo = metadataService.lookupPartition(bucketId, objectKey);
        cache.put(cacheKey, partitionInfo, metadataService.getVersion(bucketId));
        return partitionInfo;
    }

    private void enforceIam(StorageCommand<?> command) {
        enforceIam(command.bucketName());
    }

    private void enforceIam(String bucketName) {
        if (pep == null) {
            return;
        }
        Principal principal = StorageAnonymousPrincipal.INSTANCE;
        try {
            pep.enforce(new AuthorizationRequest(
                    principal,
                    "storage:*",
                    new URN(principal.getOrgId(), principal.getAccountId(), "bucket", bucketName),
                    Map.of()
            ));
        } catch (com.mycloud.security.iam.AccessDeniedException ex) {
            throw new StorageException("Access denied for bucket " + bucketName, "AccessDenied", 403, ex);
        }
    }

    private void evictStaleEntries() {
        for (Map.Entry<String, Long> entry : cache.versions().entrySet()) {
            String bucketId = entry.getKey().split("\\|", 2)[0];
            if (metadataService.getVersion(bucketId) > entry.getValue()) {
                cache.invalidateBucket(bucketId);
            }
        }
    }
}

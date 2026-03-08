package com.mycloud.storage.async.replication;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.GetObjectResult;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.PutObjectResult;
import com.mycloud.storage.async.changelog.ChangeLogConsumer;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.metadata.ObjectOperationService;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.OperationType;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.operation.PartitionContext;
import com.mycloud.storage.repository.ObjectVersionRepository;
import com.mycloud.storage.repository.ReplicationRuleRepository;

import java.util.List;
import java.util.Objects;

/**
 * Replays committed object mutations into destination buckets according to replication rules.
 */
public final class ReplicationWorker implements ChangeLogConsumer {

    private final BucketDirectory bucketDirectory;
    private final MetadataService metadataService;
    private final ObjectOperationService objectOperationService;
    private final ObjectVersionRepository objectVersionRepository;
    private final ReplicationRuleRepository replicationRuleRepository;
    private final MetricsCollector metricsCollector;

    public ReplicationWorker(BucketDirectory bucketDirectory,
                             MetadataService metadataService,
                             ObjectOperationService objectOperationService,
                             ObjectVersionRepository objectVersionRepository,
                             ReplicationRuleRepository replicationRuleRepository,
                             MetricsCollector metricsCollector) {
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
        this.objectVersionRepository = Objects.requireNonNull(objectVersionRepository, "objectVersionRepository must not be null");
        this.replicationRuleRepository = Objects.requireNonNull(replicationRuleRepository, "replicationRuleRepository must not be null");
        this.metricsCollector = metricsCollector;
    }

    @Override
    public void onEntries(List<ChangeLogEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        for (ChangeLogEntry entry : entries) {
            for (com.mycloud.storage.model.ReplicationRule rule : replicationRuleRepository.findBySourceBucket(entry.bucketId())) {
                if (!rule.enabled() || !entry.objectKey().startsWith(rule.filterPrefix())) {
                    continue;
                }
                replicateWithRetries(entry, rule);
            }
        }
    }

    @Override
    public String getConsumerId() {
        return "storage-replication-worker";
    }

    public ReplicationResult replicateObject(String sourceBucketId,
                                             String objectKey,
                                             String versionId,
                                             String destinationBucketId) {
        ChangeLogEntry syntheticEntry = new ChangeLogEntry(
                "repl-" + versionId,
                sourceBucketId,
                objectKey,
                versionId,
                OperationType.PUT,
                null,
                null,
                System.currentTimeMillis(),
                metadataService.lookupPartition(sourceBucketId, objectKey).shardId(),
                System.currentTimeMillis()
        );
        com.mycloud.storage.model.ReplicationRule rule = replicationRuleRepository.findBySourceBucket(sourceBucketId).stream()
                .filter(candidate -> candidate.destinationBucketId().equals(destinationBucketId))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No replication rule from " + sourceBucketId + " to " + destinationBucketId));
        return replicateSingleEntry(syntheticEntry, rule);
    }

    private void replicateWithRetries(ChangeLogEntry entry, com.mycloud.storage.model.ReplicationRule rule) {
        int maxRetries = Math.max(1, rule.maxRetries());
        RuntimeException lastFailure = null;
        long start = System.currentTimeMillis();
        for (int attempt = 1; attempt <= maxRetries; attempt++) {
            try {
                ReplicationResult result = replicateSingleEntry(entry, rule);
                if (result.replicated()) {
                    if (metricsCollector != null) {
                        metricsCollector.recordRequest("storage.replication");
                        metricsCollector.recordLatency("storage.replication", System.currentTimeMillis() - start);
                    }
                    return;
                }
                return;
            } catch (RuntimeException ex) {
                lastFailure = ex;
            }
        }
        markSourceReplicationStatus(entry, ReplicationStatus.FAILED);
        if (metricsCollector != null) {
            metricsCollector.recordError("storage.replication", 500);
        }
        if (lastFailure != null) {
            throw lastFailure;
        }
    }

    private ReplicationResult replicateSingleEntry(ChangeLogEntry entry,
                                                   com.mycloud.storage.model.ReplicationRule rule) {
        BucketDirectoryEntry sourceBucket = bucketDirectory.getBucketById(entry.bucketId());
        BucketDirectoryEntry destinationBucket = bucketDirectory.getBucketById(rule.destinationBucketId());
        ObjectVersion sourceVersion = objectVersionRepository.findByBucketKeyAndVersion(
                        entry.bucketId(),
                        entry.objectKey(),
                        entry.versionId())
                .orElse(null);

        if (entry.operationType() == OperationType.DELETE) {
            return ReplicationResult.skipped("Version-specific deletes are not replicated");
        }
        if (sourceVersion == null && entry.operationType() != OperationType.DELETE_MARKER) {
            return ReplicationResult.skipped("Source version no longer exists");
        }
        if (isAlreadyReplicated(destinationBucket.bucketId(), entry.objectKey(), sourceBucket.homeRegion(), entry.versionId())) {
            markSourceReplicationStatus(entry, ReplicationStatus.COMPLETED);
            return ReplicationResult.replicated(destinationBucket.bucketId(), entry.objectKey(), entry.versionId());
        }

        PartitionContext destinationContext = PartitionContext.fromPartition(
                metadataService.lookupPartition(destinationBucket.bucketId(), entry.objectKey()));

        if (entry.operationType() == OperationType.DELETE_MARKER || (sourceVersion != null && sourceVersion.deleteMarker())) {
            if (!rule.replicateDeleteMarkers()) {
                return ReplicationResult.skipped("Delete marker replication disabled");
            }
            objectOperationService.deleteObject(new DeleteObjectRequest(
                    destinationBucket.bucketName(),
                    entry.objectKey(),
                    null
            ), destinationContext);
            patchReplicaMetadata(destinationBucket.bucketId(), entry.objectKey(), sourceBucket.homeRegion(), entry.versionId());
            markSourceReplicationStatus(entry, ReplicationStatus.COMPLETED);
            return ReplicationResult.replicated(destinationBucket.bucketId(), entry.objectKey(), entry.versionId());
        }

        PartitionContext sourceContext = PartitionContext.fromPartition(
                metadataService.lookupPartition(sourceBucket.bucketId(), entry.objectKey()));
        GetObjectResult payload = objectOperationService.getObject(new GetObjectRequest(
                sourceBucket.bucketName(),
                entry.objectKey(),
                entry.versionId(),
                null,
                null
        ), sourceContext);

        PutObjectResult destinationWrite = objectOperationService.putObject(new PutObjectRequest(
                destinationBucket.bucketName(),
                entry.objectKey(),
                payload.payload(),
                sourceVersion.metadataBlob(),
                sourceVersion.tagsBlob(),
                sourceVersion.aclBlobOrRef(),
                sourceVersion.checksumAlgorithm(),
                sourceVersion.checksumValue(),
                null,
                null,
                sourceVersion.storageClass()
        ), destinationContext);

        ObjectVersion replicatedVersion = objectVersionRepository.findByBucketKeyAndVersion(
                        destinationBucket.bucketId(),
                        entry.objectKey(),
                        destinationWrite.versionId())
                .orElseThrow(() -> new IllegalStateException("Replicated version was not persisted"));
        objectVersionRepository.save(new ObjectVersion(
                replicatedVersion.bucketId(),
                replicatedVersion.objectKey(),
                replicatedVersion.versionId(),
                replicatedVersion.state(),
                replicatedVersion.manifestId(),
                replicatedVersion.deleteMarker(),
                replicatedVersion.metadataBlob(),
                replicatedVersion.tagsBlob(),
                replicatedVersion.aclBlobOrRef(),
                replicatedVersion.createdHlc(),
                sourceBucket.homeRegion(),
                ReplicationStatus.REPLICA,
                replicatedVersion.etag(),
                replicatedVersion.checksumAlgorithm(),
                replicatedVersion.checksumValue(),
                replicatedVersion.sizeBytes(),
                replicatedVersion.storageClass(),
                entry.versionId()
        ));
        markSourceReplicationStatus(entry, ReplicationStatus.COMPLETED);
        return ReplicationResult.replicated(destinationBucket.bucketId(), entry.objectKey(), destinationWrite.versionId());
    }

    private boolean isAlreadyReplicated(String destinationBucketId,
                                        String objectKey,
                                        String sourceRegion,
                                        String sourceVersionId) {
        return objectVersionRepository.findByBucketAndKey(destinationBucketId, objectKey).stream()
                .anyMatch(version -> sourceVersionId.equals(version.sourceVersionId())
                        && sourceRegion.equals(version.sourceRegion()));
    }

    private void patchReplicaMetadata(String destinationBucketId,
                                      String objectKey,
                                      String sourceRegion,
                                      String sourceVersionId) {
        ObjectVersion latestDestinationVersion = objectVersionRepository.findByBucketAndKey(destinationBucketId, objectKey).stream()
                .findFirst()
                .orElse(null);
        if (latestDestinationVersion == null) {
            return;
        }
        objectVersionRepository.save(new ObjectVersion(
                latestDestinationVersion.bucketId(),
                latestDestinationVersion.objectKey(),
                latestDestinationVersion.versionId(),
                latestDestinationVersion.state(),
                latestDestinationVersion.manifestId(),
                latestDestinationVersion.deleteMarker(),
                latestDestinationVersion.metadataBlob(),
                latestDestinationVersion.tagsBlob(),
                latestDestinationVersion.aclBlobOrRef(),
                latestDestinationVersion.createdHlc(),
                sourceRegion,
                ReplicationStatus.REPLICA,
                latestDestinationVersion.etag(),
                latestDestinationVersion.checksumAlgorithm(),
                latestDestinationVersion.checksumValue(),
                latestDestinationVersion.sizeBytes(),
                latestDestinationVersion.storageClass(),
                sourceVersionId
        ));
    }

    private void markSourceReplicationStatus(ChangeLogEntry entry, ReplicationStatus status) {
        ObjectVersion sourceVersion = objectVersionRepository.findByBucketKeyAndVersion(
                        entry.bucketId(),
                        entry.objectKey(),
                        entry.versionId())
                .orElse(null);
        if (sourceVersion == null) {
            return;
        }
        objectVersionRepository.save(new ObjectVersion(
                sourceVersion.bucketId(),
                sourceVersion.objectKey(),
                sourceVersion.versionId(),
                sourceVersion.state(),
                sourceVersion.manifestId(),
                sourceVersion.deleteMarker(),
                sourceVersion.metadataBlob(),
                sourceVersion.tagsBlob(),
                sourceVersion.aclBlobOrRef(),
                sourceVersion.createdHlc(),
                sourceVersion.sourceRegion(),
                status,
                sourceVersion.etag(),
                sourceVersion.checksumAlgorithm(),
                sourceVersion.checksumValue(),
                sourceVersion.sizeBytes(),
                sourceVersion.storageClass(),
                sourceVersion.sourceVersionId()
        ));
    }

    public record ReplicationResult(boolean replicated, String destinationBucketId, String objectKey, String versionId, String message) {
        public static ReplicationResult replicated(String destinationBucketId, String objectKey, String versionId) {
            return new ReplicationResult(true, destinationBucketId, objectKey, versionId, null);
        }

        public static ReplicationResult skipped(String message) {
            return new ReplicationResult(false, null, null, null, message);
        }
    }
}

package com.mycloud.storage.async.gc;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.storage.async.changelog.ChangeLogConsumer;
import com.mycloud.storage.dataplane.StorageNodeAdapter;
import com.mycloud.storage.dataplane.StorageNodeManager;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.MultipartUploadState;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.operation.PartitionContext;
import com.mycloud.storage.repository.MultipartPartRepository;
import com.mycloud.storage.repository.MultipartUploadRepository;
import com.mycloud.storage.repository.ObjectVersionRepository;

import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Removes orphaned payloads after a grace period while keeping shared manifests safe.
 */
public final class GarbageCollector implements ChangeLogConsumer {

    private final MetadataService metadataService;
    private final ObjectVersionRepository objectVersionRepository;
    private final MultipartUploadRepository multipartUploadRepository;
    private final MultipartPartRepository multipartPartRepository;
    private final StorageNodeManager storageNodeManager;
    private final MetricsCollector metricsCollector;
    private final long gracePeriodMs;
    private final long multipartTimeoutMs;
    private final ConcurrentHashMap<String, Long> gcObservedAt = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> retryAfter = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Integer> retryCounts = new ConcurrentHashMap<>();
    private final LinkedHashSet<String> trackedBuckets = new LinkedHashSet<>();

    public GarbageCollector(MetadataService metadataService,
                            ObjectVersionRepository objectVersionRepository,
                            MultipartUploadRepository multipartUploadRepository,
                            MultipartPartRepository multipartPartRepository,
                            StorageNodeManager storageNodeManager,
                            MetricsCollector metricsCollector) {
        this(metadataService, objectVersionRepository, multipartUploadRepository, multipartPartRepository,
                storageNodeManager, metricsCollector, Duration.ofHours(24).toMillis(), Duration.ofDays(7).toMillis());
    }

    public GarbageCollector(MetadataService metadataService,
                            ObjectVersionRepository objectVersionRepository,
                            MultipartUploadRepository multipartUploadRepository,
                            MultipartPartRepository multipartPartRepository,
                            StorageNodeManager storageNodeManager,
                            MetricsCollector metricsCollector,
                            long gracePeriodMs,
                            long multipartTimeoutMs) {
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.objectVersionRepository = Objects.requireNonNull(objectVersionRepository, "objectVersionRepository must not be null");
        this.multipartUploadRepository = Objects.requireNonNull(multipartUploadRepository, "multipartUploadRepository must not be null");
        this.multipartPartRepository = Objects.requireNonNull(multipartPartRepository, "multipartPartRepository must not be null");
        this.storageNodeManager = Objects.requireNonNull(storageNodeManager, "storageNodeManager must not be null");
        this.metricsCollector = metricsCollector;
        this.gracePeriodMs = gracePeriodMs;
        this.multipartTimeoutMs = multipartTimeoutMs;
    }

    @Override
    public void onEntries(List<ChangeLogEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        synchronized (trackedBuckets) {
            for (ChangeLogEntry entry : entries) {
                trackedBuckets.add(entry.bucketId());
            }
        }
        collectEligibleVersions();
        collectOrphanedMultipartParts();
    }

    @Override
    public String getConsumerId() {
        return "storage-garbage-collector";
    }

    public void collectEligibleVersions() {
        long now = System.currentTimeMillis();
        List<String> bucketIds;
        synchronized (trackedBuckets) {
            bucketIds = List.copyOf(trackedBuckets);
        }
        for (String bucketId : bucketIds) {
            for (ObjectVersion version : objectVersionRepository.findByState(bucketId, ObjectVersionState.GC_ELIGIBLE)) {
                long observedAt = gcObservedAt.computeIfAbsent(version.versionId(), ignored -> now);
                if ((now - observedAt) < gracePeriodMs || !canAttempt(version.versionId(), now)) {
                    continue;
                }
                try {
                    deleteVersionPayload(version);
                    objectVersionRepository.delete(version.bucketId(), version.objectKey(), version.versionId());
                    gcObservedAt.remove(version.versionId());
                    clearRetry(version.versionId());
                    if (metricsCollector != null) {
                        metricsCollector.recordRequest("storage.gc.version");
                        metricsCollector.recordSaturation("storage.gc.bytes-reclaimed",
                                Math.min(1.0, version.sizeBytes() / (1024.0 * 1024.0 * 1024.0)));
                    }
                } catch (RuntimeException ex) {
                    scheduleRetry(version.versionId(), now);
                    if (metricsCollector != null) {
                        metricsCollector.recordError("storage.gc.version", 500);
                    }
                }
            }
        }
    }

    public void collectOrphanedMultipartParts() {
        long now = System.currentTimeMillis();
        collectTimedOutUploads(multipartUploadRepository.findByState(MultipartUploadState.ABORTED), now);
        collectTimedOutUploads(multipartUploadRepository.findByState(MultipartUploadState.INITIATED), now);
    }

    private void collectTimedOutUploads(List<MultipartUpload> uploads, long now) {
        for (MultipartUpload upload : uploads) {
            if ((now - upload.initiatedAt()) < multipartTimeoutMs || !canAttempt(upload.uploadId(), now)) {
                continue;
            }
            try {
                PartitionContext context = PartitionContext.fromPartition(
                        metadataService.lookupPartition(upload.bucketId(), upload.objectKey()));
                StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(
                        context.leaderNodeId(),
                        context.leaderAvailabilityZone()
                );
                for (MultipartPart part : multipartPartRepository.findByUpload(upload.uploadId())) {
                    adapter.deletePayload(part.tempManifestId());
                }
                multipartPartRepository.deleteByUpload(upload.uploadId());
                multipartUploadRepository.delete(upload.uploadId());
                clearRetry(upload.uploadId());
                if (metricsCollector != null) {
                    metricsCollector.recordRequest("storage.gc.multipart");
                }
            } catch (RuntimeException ex) {
                scheduleRetry(upload.uploadId(), now);
                if (metricsCollector != null) {
                    metricsCollector.recordError("storage.gc.multipart", 500);
                }
            }
        }
    }

    private void deleteVersionPayload(ObjectVersion version) {
        if (version.manifestId() == null || isStillReferenced(version.bucketId(), version.manifestId(), version.versionId())) {
            return;
        }
        PartitionContext context = PartitionContext.fromPartition(
                metadataService.lookupPartition(version.bucketId(), version.objectKey()));
        StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(
                context.leaderNodeId(),
                context.leaderAvailabilityZone()
        );
        adapter.deletePayload(version.manifestId());
    }

    private boolean isStillReferenced(String bucketId, String manifestId, String versionId) {
        return objectVersionRepository.findByState(bucketId, ObjectVersionState.COMMITTED).stream()
                .anyMatch(candidate -> manifestId.equals(candidate.manifestId()) && !versionId.equals(candidate.versionId()));
    }

    private boolean canAttempt(String key, long now) {
        return retryAfter.getOrDefault(key, 0L) <= now;
    }

    private void scheduleRetry(String key, long now) {
        int attempt = retryCounts.merge(key, 1, Integer::sum);
        long backoffMs = Math.min(60_000L, 1_000L * (1L << Math.min(attempt, 5)));
        retryAfter.put(key, now + backoffMs);
    }

    private void clearRetry(String key) {
        retryAfter.remove(key);
        retryCounts.remove(key);
    }
}

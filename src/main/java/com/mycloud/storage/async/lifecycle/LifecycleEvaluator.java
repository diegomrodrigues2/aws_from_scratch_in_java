package com.mycloud.storage.async.lifecycle;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.async.changelog.ChangeLogConsumer;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.metadata.ObjectOperationService;
import com.mycloud.storage.metadata.VersioningService;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.operation.PartitionContext;
import com.mycloud.storage.repository.LifecycleRuleRepository;
import com.mycloud.storage.repository.ObjectHeadRepository;
import com.mycloud.storage.repository.ObjectVersionRepository;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Materializes lifecycle actions and applies the resulting metadata mutations.
 */
public final class LifecycleEvaluator implements ChangeLogConsumer {

    private static final long MILLIS_PER_DAY = 24L * 60L * 60L * 1_000L;

    private final BucketDirectory bucketDirectory;
    private final MetadataService metadataService;
    private final ObjectOperationService objectOperationService;
    private final VersioningService versioningService;
    private final ObjectHeadRepository objectHeadRepository;
    private final ObjectVersionRepository objectVersionRepository;
    private final LifecycleRuleRepository lifecycleRuleRepository;
    private final List<LifecycleStrategy> strategies;
    private final MetricsCollector metricsCollector;
    private final java.util.Set<String> evaluationsInFlight = ConcurrentHashMap.newKeySet();
    private final CopyOnWriteArrayList<TransitionAction> transitionQueue = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<ExpirationAction> expireCurrentQueue = new CopyOnWriteArrayList<>();
    private final CopyOnWriteArrayList<NonCurrentExpirationAction> expireNonCurrentQueue = new CopyOnWriteArrayList<>();

    public LifecycleEvaluator(BucketDirectory bucketDirectory,
                              MetadataService metadataService,
                              ObjectOperationService objectOperationService,
                              VersioningService versioningService,
                              ObjectHeadRepository objectHeadRepository,
                              ObjectVersionRepository objectVersionRepository,
                              LifecycleRuleRepository lifecycleRuleRepository,
                              List<LifecycleStrategy> strategies,
                              MetricsCollector metricsCollector) {
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
        this.versioningService = Objects.requireNonNull(versioningService, "versioningService must not be null");
        this.objectHeadRepository = Objects.requireNonNull(objectHeadRepository, "objectHeadRepository must not be null");
        this.objectVersionRepository = Objects.requireNonNull(objectVersionRepository, "objectVersionRepository must not be null");
        this.lifecycleRuleRepository = Objects.requireNonNull(lifecycleRuleRepository, "lifecycleRuleRepository must not be null");
        this.strategies = strategies == null || strategies.isEmpty()
                ? List.of(new AgeBasedStrategy(), new SizeBasedStrategy(), new TagBasedStrategy())
                : List.copyOf(strategies);
        this.metricsCollector = metricsCollector;
    }

    @Override
    public void onEntries(List<ChangeLogEntry> entries) {
        if (entries == null || entries.isEmpty()) {
            return;
        }
        LinkedHashSet<String> affectedBuckets = new LinkedHashSet<>();
        for (ChangeLogEntry entry : entries) {
            affectedBuckets.add(entry.bucketId());
        }
        affectedBuckets.forEach(this::evaluate);
    }

    @Override
    public String getConsumerId() {
        return "storage-lifecycle-evaluator";
    }

    public void evaluate(String bucketId) {
        if (!evaluationsInFlight.add(bucketId)) {
            return;
        }
        long start = System.currentTimeMillis();
        try {
            List<LifecycleRule> rules = lifecycleRuleRepository.findByBucket(bucketId).stream()
                    .filter(LifecycleRule::enabled)
                    .toList();
            if (rules.isEmpty()) {
                return;
            }

            for (ObjectHead head : objectHeadRepository.rangeScan(bucketId, "", Character.toString(Character.MAX_VALUE), Integer.MAX_VALUE)) {
                List<ObjectVersion> versions = versioningService.listVersionsForKey(bucketId, head.objectKey());
                for (LifecycleRule rule : rules) {
                    if (!head.objectKey().startsWith(rule.filterPrefix())) {
                        continue;
                    }
                    evaluateRule(bucketId, head, versions, rule);
                }
            }

            if (metricsCollector != null) {
                metricsCollector.recordRequest("storage.lifecycle.evaluate");
                metricsCollector.recordLatency("storage.lifecycle.evaluate", System.currentTimeMillis() - start);
            }
        } finally {
            evaluationsInFlight.remove(bucketId);
        }
    }

    public List<TransitionAction> transitionQueue() {
        return List.copyOf(transitionQueue);
    }

    public List<ExpirationAction> expireCurrentQueue() {
        return List.copyOf(expireCurrentQueue);
    }

    public List<NonCurrentExpirationAction> expireNonCurrentQueue() {
        return List.copyOf(expireNonCurrentQueue);
    }

    private void evaluateRule(String bucketId,
                              ObjectHead head,
                              List<ObjectVersion> versions,
                              LifecycleRule rule) {
        long now = System.currentTimeMillis();
        for (ObjectVersion version : versions) {
            if (version.state() == ObjectVersionState.GC_ELIGIBLE || version.replicationStatus() == ReplicationStatus.PENDING) {
                continue;
            }
            if (!strategies.stream().allMatch(strategy -> strategy.isEligible(head, version, rule))) {
                continue;
            }

            boolean currentVersion = version.versionId().equals(head.currentVersionId());
            long ageDays = Math.max(0L, (now - version.createdHlc()) / MILLIS_PER_DAY);

            if (currentVersion && !head.deletedCurrent()) {
                applyTransitions(bucketId, head, version, rule, ageDays);
                if (rule.expirationDays() > 0 && ageDays >= rule.expirationDays()) {
                    expireCurrent(bucketId, head, version, rule);
                }
            }

            if (!currentVersion && rule.noncurrentVersionExpirationDays() > 0
                    && ageDays >= rule.noncurrentVersionExpirationDays()) {
                expireNonCurrent(rule, version);
            }
        }
    }

    private void applyTransitions(String bucketId,
                                  ObjectHead head,
                                  ObjectVersion version,
                                  LifecycleRule rule,
                                  long ageDays) {
        LifecycleRule.Transition transition = rule.transitions().stream()
                .filter(candidate -> ageDays >= candidate.days())
                .sorted((left, right) -> Integer.compare(right.days(), left.days()))
                .findFirst()
                .orElse(null);
        if (transition == null || transition.targetStorageClass() == version.storageClass()) {
            return;
        }

        transitionQueue.addIfAbsent(new TransitionAction(bucketId, version.objectKey(), version.versionId(), transition.targetStorageClass()));
        saveVersion(copyVersion(version, transition.targetStorageClass(), version.replicationStatus()));
        objectHeadRepository.save(new ObjectHead(
                head.bucketId(),
                head.objectKey(),
                head.currentVersionId(),
                head.deletedCurrent(),
                head.etag(),
                head.checksumAlg(),
                head.checksumValue(),
                head.sizeBytes(),
                transition.targetStorageClass(),
                head.lastModifiedHlc()
        ));
    }

    private void expireCurrent(String bucketId,
                               ObjectHead head,
                               ObjectVersion version,
                               LifecycleRule rule) {
        ExpirationAction action = new ExpirationAction(bucketId, version.objectKey(), version.versionId(), rule.ruleId());
        if (!expireCurrentQueue.addIfAbsent(action)) {
            return;
        }

        BucketDirectoryEntry bucket = bucketDirectory.getBucketById(bucketId);
        PartitionContext context = PartitionContext.fromPartition(metadataService.lookupPartition(bucketId, version.objectKey()));
        objectOperationService.deleteObject(new DeleteObjectRequest(bucket.bucketName(), version.objectKey(), null), context);
    }

    private void expireNonCurrent(LifecycleRule rule, ObjectVersion version) {
        NonCurrentExpirationAction action = new NonCurrentExpirationAction(
                version.bucketId(),
                version.objectKey(),
                version.versionId(),
                rule.ruleId()
        );
        if (!expireNonCurrentQueue.addIfAbsent(action)) {
            return;
        }
        versioningService.markGcEligible(version);
    }

    private void saveVersion(ObjectVersion version) {
        objectVersionRepository.save(version);
    }

    private ObjectVersion copyVersion(ObjectVersion version,
                                      StorageClass storageClass,
                                      ReplicationStatus replicationStatus) {
        return new ObjectVersion(
                version.bucketId(),
                version.objectKey(),
                version.versionId(),
                version.state(),
                version.manifestId(),
                version.deleteMarker(),
                version.metadataBlob(),
                version.tagsBlob(),
                version.aclBlobOrRef(),
                version.createdHlc(),
                version.sourceRegion(),
                replicationStatus,
                version.etag(),
                version.checksumAlgorithm(),
                version.checksumValue(),
                version.sizeBytes(),
                storageClass,
                version.sourceVersionId()
        );
    }

    public record TransitionAction(String bucketId, String objectKey, String versionId, StorageClass targetStorageClass) {}

    public record ExpirationAction(String bucketId, String objectKey, String versionId, String ruleId) {}

    public record NonCurrentExpirationAction(String bucketId, String objectKey, String versionId, String ruleId) {}
}

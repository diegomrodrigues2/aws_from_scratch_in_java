package com.mycloud.storage.controlplane;

import com.mycloud.storage.api.CreateBucketRequest;
import com.mycloud.storage.controlplane.state.ActiveState;
import com.mycloud.storage.controlplane.state.BucketStateMachine;
import com.mycloud.storage.controlplane.state.CreatingState;
import com.mycloud.storage.exception.BucketAlreadyExistsException;
import com.mycloud.storage.exception.BucketNotEmptyException;
import com.mycloud.storage.exception.NoSuchBucketException;
import com.mycloud.storage.exception.StorageException;
import com.mycloud.storage.metadata.MetadataService;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.model.VersioningConfig;
import com.mycloud.storage.model.enums.VersioningState;
import com.mycloud.storage.repository.BucketDirectoryRepository;
import com.mycloud.storage.repository.LifecycleRuleRepository;
import com.mycloud.storage.repository.MultipartUploadRepository;
import com.mycloud.storage.repository.ObjectHeadRepository;
import com.mycloud.storage.repository.ReplicationRuleRepository;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

public final class BucketDirectory {

    private static final Pattern BUCKET_NAME_PATTERN = Pattern.compile("^[a-z0-9](?:[a-z0-9.-]{1,61}[a-z0-9])$");
    private static final Pattern IP_ADDRESS_PATTERN = Pattern.compile("^\\d{1,3}(?:\\.\\d{1,3}){3}$");

    private final BucketDirectoryRepository bucketRepository;
    private final LifecycleRuleRepository lifecycleRuleRepository;
    private final ReplicationRuleRepository replicationRuleRepository;
    private final ObjectHeadRepository objectHeadRepository;
    private final MultipartUploadRepository multipartUploadRepository;
    private final MetadataService metadataService;
    private final ConcurrentHashMap<String, VersioningConfig> versioningConfigs = new ConcurrentHashMap<>();

    public BucketDirectory(BucketDirectoryRepository bucketRepository,
                           LifecycleRuleRepository lifecycleRuleRepository,
                           ReplicationRuleRepository replicationRuleRepository,
                           ObjectHeadRepository objectHeadRepository,
                           MultipartUploadRepository multipartUploadRepository,
                           MetadataService metadataService) {
        this.bucketRepository = Objects.requireNonNull(bucketRepository, "bucketRepository must not be null");
        this.lifecycleRuleRepository = Objects.requireNonNull(lifecycleRuleRepository, "lifecycleRuleRepository must not be null");
        this.replicationRuleRepository = Objects.requireNonNull(replicationRuleRepository, "replicationRuleRepository must not be null");
        this.objectHeadRepository = Objects.requireNonNull(objectHeadRepository, "objectHeadRepository must not be null");
        this.multipartUploadRepository = Objects.requireNonNull(multipartUploadRepository, "multipartUploadRepository must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
    }

    public BucketDirectoryEntry createBucket(CreateBucketRequest request) {
        Objects.requireNonNull(request, "request must not be null");
        validateBucketName(request.bucketName());
        if (bucketRepository.existsByName(request.bucketName())) {
            throw new BucketAlreadyExistsException(request.bucketName());
        }

        BucketStateMachine stateMachine = new BucketStateMachine(new CreatingState());
        long now = System.currentTimeMillis();
        BucketDirectoryEntry creating = new BucketDirectoryEntry(
                request.bucketName(),
                buildBucketId(request.bucketName()),
                request.ownerTenantId(),
                request.homeRegion(),
                VersioningState.DISABLED,
                null,
                null,
                stateMachine.getStatus(),
                now
        );
        bucketRepository.save(creating);
        metadataService.initializePartitions(creating.bucketId(), creating.homeRegion());
        stateMachine.onCreateCompleted();

        BucketDirectoryEntry active = new BucketDirectoryEntry(
                creating.bucketName(),
                creating.bucketId(),
                creating.ownerTenantId(),
                creating.homeRegion(),
                creating.versioningState(),
                creating.lifecycleCfgRef(),
                creating.replicationCfgRef(),
                stateMachine.getStatus(),
                creating.createdAt()
        );
        bucketRepository.save(active);
        versioningConfigs.put(active.bucketId(), new VersioningConfig(active.bucketId(), VersioningState.DISABLED, now));
        return active;
    }

    public BucketDirectoryEntry headBucket(String bucketName) {
        return getBucket(bucketName);
    }

    public void deleteBucket(String bucketName, String tenantId) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        if (!entry.ownerTenantId().equals(tenantId)) {
            throw new StorageException("Bucket owner mismatch for " + bucketName, "AccessDenied", 403);
        }
        if (objectHeadRepository.countByBucket(entry.bucketId()) > 0
                || multipartUploadRepository.findByBucket(entry.bucketId()).stream()
                .anyMatch(upload -> upload.state() == com.mycloud.storage.model.enums.MultipartUploadState.INITIATED)) {
            throw new BucketNotEmptyException(bucketName);
        }
        BucketStateMachine stateMachine = new BucketStateMachine(new ActiveState());
        stateMachine.onDeleteRequested();
        BucketDirectoryEntry deleting = new BucketDirectoryEntry(
                entry.bucketName(),
                entry.bucketId(),
                entry.ownerTenantId(),
                entry.homeRegion(),
                entry.versioningState(),
                entry.lifecycleCfgRef(),
                entry.replicationCfgRef(),
                stateMachine.getStatus(),
                entry.createdAt()
        );
        bucketRepository.save(deleting);
        lifecycleRuleRepository.deleteByBucket(entry.bucketId());
        replicationRuleRepository.deleteBySourceBucket(entry.bucketId());
        versioningConfigs.remove(entry.bucketId());
        metadataService.deleteBucketPartitions(entry.bucketId());
        bucketRepository.delete(bucketName);
    }

    public List<BucketDirectoryEntry> listBuckets(String tenantId) {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
        return bucketRepository.findByOwner(tenantId);
    }

    public void putBucketVersioning(String bucketName, VersioningState state) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        if (entry.versioningState() == VersioningState.ENABLED && state == VersioningState.DISABLED) {
            throw new StorageException("Versioning cannot be disabled once enabled", "InvalidBucketState", 400);
        }
        BucketDirectoryEntry updated = new BucketDirectoryEntry(
                entry.bucketName(),
                entry.bucketId(),
                entry.ownerTenantId(),
                entry.homeRegion(),
                state,
                entry.lifecycleCfgRef(),
                entry.replicationCfgRef(),
                entry.status(),
                entry.createdAt()
        );
        bucketRepository.save(updated);
        versioningConfigs.put(entry.bucketId(), new VersioningConfig(entry.bucketId(), state, System.currentTimeMillis()));
    }

    public VersioningConfig getBucketVersioning(String bucketName) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        return versioningConfigs.computeIfAbsent(entry.bucketId(),
                ignored -> new VersioningConfig(entry.bucketId(), entry.versioningState(), System.currentTimeMillis()));
    }

    public void putBucketLifecycleConfiguration(String bucketName, List<LifecycleRule> rules) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        lifecycleRuleRepository.deleteByBucket(entry.bucketId());
        for (LifecycleRule rule : rules == null ? List.<LifecycleRule>of() : rules) {
            LifecycleRule scoped = new LifecycleRule(
                    rule.ruleId(),
                    entry.bucketId(),
                    rule.enabled(),
                    rule.filterPrefix(),
                    rule.filterTags(),
                    rule.transitions(),
                    rule.expirationDays(),
                    rule.noncurrentVersionExpirationDays()
            );
            lifecycleRuleRepository.save(scoped);
        }
    }

    public List<LifecycleRule> getBucketLifecycleConfiguration(String bucketName) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        return lifecycleRuleRepository.findByBucket(entry.bucketId());
    }

    public void putBucketReplication(String bucketName, List<ReplicationRule> rules) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        if (entry.versioningState() == VersioningState.DISABLED) {
            throw new StorageException("Replication requires versioning to be enabled on the source bucket", "InvalidBucketState", 400);
        }
        replicationRuleRepository.deleteBySourceBucket(entry.bucketId());
        for (ReplicationRule rule : rules == null ? List.<ReplicationRule>of() : rules) {
            BucketDirectoryEntry destinationBucket = getBucketById(rule.destinationBucketId());
            if (destinationBucket.versioningState() == VersioningState.DISABLED) {
                throw new StorageException("Replication requires versioning to be enabled on the destination bucket", "InvalidBucketState", 400);
            }
            ReplicationRule scoped = new ReplicationRule(
                    rule.ruleId(),
                    entry.bucketId(),
                    rule.destinationBucketId(),
                    rule.destinationRegion(),
                    rule.enabled(),
                    rule.filterPrefix(),
                    rule.replicateDeleteMarkers(),
                    rule.maxRetries()
            );
            replicationRuleRepository.save(scoped);
        }
    }

    public List<ReplicationRule> getBucketReplication(String bucketName) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        return replicationRuleRepository.findBySourceBucket(entry.bucketId());
    }

    public BucketDirectoryEntry requireActiveBucket(String bucketName) {
        BucketDirectoryEntry entry = getBucket(bucketName);
        if (entry.status() != com.mycloud.storage.model.enums.BucketStatus.ACTIVE) {
            throw new StorageException("Bucket is not active: " + bucketName, "BucketNotActive", 409);
        }
        return entry;
    }

    public BucketDirectoryEntry getBucketById(String bucketId) {
        return bucketRepository.findByBucketId(bucketId)
                .orElseThrow(() -> new NoSuchBucketException(bucketId));
    }

    private BucketDirectoryEntry getBucket(String bucketName) {
        return bucketRepository.findByName(bucketName)
                .orElseThrow(() -> new NoSuchBucketException(bucketName));
    }

    private void validateBucketName(String bucketName) {
        if (bucketName == null || bucketName.length() < 3 || bucketName.length() > 63) {
            throw new StorageException("Invalid bucket name: " + bucketName, "InvalidBucketName", 400);
        }
        if (!BUCKET_NAME_PATTERN.matcher(bucketName).matches()) {
            throw new StorageException("Invalid bucket name: " + bucketName, "InvalidBucketName", 400);
        }
        if (bucketName.startsWith(".") || bucketName.endsWith(".") || bucketName.contains("..")) {
            throw new StorageException("Invalid bucket name: " + bucketName, "InvalidBucketName", 400);
        }
        if (IP_ADDRESS_PATTERN.matcher(bucketName).matches()) {
            throw new StorageException("Bucket name must not be an IP address: " + bucketName, "InvalidBucketName", 400);
        }
    }

    private String buildBucketId(String bucketName) {
        return "bucket-" + Integer.toHexString(bucketName.hashCode()).replace('-', 'a');
    }
}

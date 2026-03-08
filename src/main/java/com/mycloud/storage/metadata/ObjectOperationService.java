package com.mycloud.storage.metadata;

import com.mycloud.storage.api.CopyObjectRequest;
import com.mycloud.storage.api.CopyObjectResult;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.DeleteObjectResult;
import com.mycloud.storage.api.DeleteObjectsRequest;
import com.mycloud.storage.api.DeleteObjectsResult;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.GetObjectResult;
import com.mycloud.storage.api.HeadObjectRequest;
import com.mycloud.storage.api.HeadObjectResult;
import com.mycloud.storage.api.ListObjectVersionsRequest;
import com.mycloud.storage.api.ListObjectVersionsResult;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.PutObjectResult;
import com.mycloud.storage.async.changelog.ChangeLog;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.dataplane.StorageNodeAdapter;
import com.mycloud.storage.dataplane.StorageNodeManager;
import com.mycloud.storage.dataplane.WritePayloadResult;
import com.mycloud.storage.exception.NoSuchKeyException;
import com.mycloud.storage.exception.PayloadTooLargeException;
import com.mycloud.storage.exception.PreconditionFailedException;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.ListObjectsV2Response;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.OperationType;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.model.enums.VersioningState;
import com.mycloud.storage.operation.PartitionContext;
import com.mycloud.storage.repository.ObjectHeadRepository;
import com.mycloud.storage.repository.ObjectVersionRepository;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;

public final class ObjectOperationService {

    private static final long SINGLE_UPLOAD_LIMIT_BYTES = 5L * 1024 * 1024 * 1024;

    private final BucketDirectory bucketDirectory;
    private final MetadataService metadataService;
    private final VersioningService versioningService;
    private final ObjectHeadRepository objectHeadRepository;
    private final ObjectVersionRepository objectVersionRepository;
    private final StorageNodeManager storageNodeManager;
    private final ChangeLog changeLog;
    private final ConcurrentHashMap<String, AtomicLong> shardSequences = new ConcurrentHashMap<>();

    public ObjectOperationService(BucketDirectory bucketDirectory,
                                  MetadataService metadataService,
                                  VersioningService versioningService,
                                  ObjectHeadRepository objectHeadRepository,
                                  ObjectVersionRepository objectVersionRepository,
                                  StorageNodeManager storageNodeManager,
                                  ChangeLog changeLog) {
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.versioningService = Objects.requireNonNull(versioningService, "versioningService must not be null");
        this.objectHeadRepository = Objects.requireNonNull(objectHeadRepository, "objectHeadRepository must not be null");
        this.objectVersionRepository = Objects.requireNonNull(objectVersionRepository, "objectVersionRepository must not be null");
        this.storageNodeManager = Objects.requireNonNull(storageNodeManager, "storageNodeManager must not be null");
        this.changeLog = Objects.requireNonNull(changeLog, "changeLog must not be null");
    }

    public PutObjectResult putObject(PutObjectRequest request, PartitionContext context) {
        return putObject(request, context, null);
    }

    public PutObjectResult putObject(PutObjectRequest request, PartitionContext context, String forcedVersionId) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(context, "context must not be null");
        if (request.payload().length > SINGLE_UPLOAD_LIMIT_BYTES) {
            throw new PayloadTooLargeException(request.payload().length);
        }

        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        ObjectHead currentHead = objectHeadRepository.findByBucketAndKey(bucket.bucketId(), request.objectKey()).orElse(null);
        checkPreconditions(currentHead, request);

        StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(context.leaderNodeId(), context.leaderAvailabilityZone());
        String manifestId = "manifest-" + UUID.randomUUID();
        WritePayloadResult payload = adapter.writePayload(
                manifestId,
                request.payload(),
                request.checksumAlgorithm(),
                request.expectedChecksum()
        );

        if (bucket.versioningState() == VersioningState.DISABLED && currentHead != null && currentHead.currentVersionId() != null) {
            objectVersionRepository.findByBucketKeyAndVersion(bucket.bucketId(), request.objectKey(), currentHead.currentVersionId())
                    .ifPresent(versioningService::markGcEligible);
        }

        ObjectVersion version = versioningService.createCommittedVersion(
                bucket.bucketId(),
                request.objectKey(),
                manifestId,
                bucket.versioningState(),
                request.metadata(),
                request.tags(),
                request.acl(),
                payload.etag(),
                request.checksumAlgorithm(),
                payload.checksumValue(),
                payload.sizeBytes(),
                request.storageClass(),
                forcedVersionId
        );

        objectHeadRepository.save(new ObjectHead(
                bucket.bucketId(),
                request.objectKey(),
                version.versionId(),
                false,
                payload.etag(),
                request.checksumAlgorithm(),
                payload.checksumValue(),
                payload.sizeBytes(),
                request.storageClass() == null ? StorageClass.STANDARD : request.storageClass(),
                System.currentTimeMillis()
        ));

        publishChange(context, bucket.bucketId(), request.objectKey(), version.versionId(), OperationType.PUT, manifestId);
        return new PutObjectResult(request.bucketName(), request.objectKey(), version.versionId(), payload.etag(), payload.checksumValue());
    }

    public GetObjectResult getObject(GetObjectRequest request, PartitionContext context) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        ObjectVersion version = resolveVersion(bucket.bucketId(), request.objectKey(), request.versionId());
        if (version.deleteMarker() || version.manifestId() == null) {
            throw new NoSuchKeyException(request.objectKey());
        }

        StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(context.leaderNodeId(), context.leaderAvailabilityZone());
        byte[] payload = request.rangeStart() == null
                ? adapter.readPayload(version.manifestId())
                : adapter.readPayloadRange(version.manifestId(), request.rangeStart(), request.rangeLength() == null ? Long.MAX_VALUE : request.rangeLength());
        long rangeStart = request.rangeStart() == null ? 0L : request.rangeStart();
        long rangeEnd = payload.length == 0 ? 0L : rangeStart + payload.length - 1;
        return new GetObjectResult(
                request.bucketName(),
                request.objectKey(),
                version.versionId(),
                payload,
                version.etag(),
                version.checksumValue(),
                version.sizeBytes(),
                request.rangeStart() == null ? 200 : 206,
                rangeStart,
                rangeEnd
        );
    }

    public HeadObjectResult headObject(HeadObjectRequest request, PartitionContext context) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        ObjectVersion version = resolveVersion(bucket.bucketId(), request.objectKey(), request.versionId());
        ObjectHead head = objectHeadRepository.findByBucketAndKey(bucket.bucketId(), request.objectKey())
                .orElseThrow(() -> new NoSuchKeyException(request.objectKey()));
        if (head.deletedCurrent() && request.versionId() == null) {
            throw new NoSuchKeyException(request.objectKey());
        }
        return new HeadObjectResult(head, version);
    }

    public DeleteObjectResult deleteObject(DeleteObjectRequest request, PartitionContext context) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        ObjectHead head = objectHeadRepository.findByBucketAndKey(bucket.bucketId(), request.objectKey()).orElse(null);

        if (request.versionId() != null) {
            ObjectVersion version = resolveVersion(bucket.bucketId(), request.objectKey(), request.versionId());
            versioningService.markGcEligible(version);
            if (head != null && Objects.equals(head.currentVersionId(), request.versionId())) {
                rebuildCurrentHead(bucket.bucketId(), request.objectKey());
            }
            publishChange(context, bucket.bucketId(), request.objectKey(), version.versionId(), OperationType.DELETE, version.manifestId());
            return new DeleteObjectResult(request.bucketName(), request.objectKey(), version.versionId(), false, true);
        }

        if (head == null) {
            return new DeleteObjectResult(request.bucketName(), request.objectKey(), null, false, false);
        }

        if (bucket.versioningState() == VersioningState.ENABLED || bucket.versioningState() == VersioningState.SUSPENDED) {
            ObjectVersion deleteMarker = versioningService.insertDeleteMarker(bucket.bucketId(), request.objectKey());
            objectHeadRepository.save(new ObjectHead(
                    bucket.bucketId(),
                    request.objectKey(),
                    deleteMarker.versionId(),
                    true,
                    deleteMarker.etag(),
                    deleteMarker.checksumAlgorithm(),
                    deleteMarker.checksumValue(),
                    0L,
                    StorageClass.STANDARD,
                    System.currentTimeMillis()
            ));
            publishChange(context, bucket.bucketId(), request.objectKey(), deleteMarker.versionId(), OperationType.DELETE_MARKER, null);
            return new DeleteObjectResult(request.bucketName(), request.objectKey(), deleteMarker.versionId(), true, true);
        }

        ObjectVersion currentVersion = resolveVersion(bucket.bucketId(), request.objectKey(), head.currentVersionId());
        versioningService.markGcEligible(currentVersion);
        objectHeadRepository.delete(bucket.bucketId(), request.objectKey());
        publishChange(context, bucket.bucketId(), request.objectKey(), currentVersion.versionId(), OperationType.DELETE, currentVersion.manifestId());
        return new DeleteObjectResult(request.bucketName(), request.objectKey(), currentVersion.versionId(), false, true);
    }

    public DeleteObjectsResult deleteObjects(DeleteObjectsRequest request, PartitionContext context) {
        List<DeleteObjectResult> deleted = new ArrayList<>();
        List<String> errors = new ArrayList<>();
        for (DeleteObjectRequest candidate : request.objects()) {
            try {
                deleted.add(deleteObject(candidate, context));
            } catch (RuntimeException ex) {
                errors.add(candidate.objectKey() + ": " + ex.getMessage());
            }
        }
        return new DeleteObjectsResult(deleted, errors);
    }

    public CopyObjectResult copyObject(CopyObjectRequest request, PartitionContext context) {
        BucketDirectoryEntry sourceBucket = bucketDirectory.requireActiveBucket(request.sourceBucketName());
        BucketDirectoryEntry destinationBucket = bucketDirectory.requireActiveBucket(request.destinationBucketName());
        PartitionContext sourceContext = PartitionContext.fromPartition(
                metadataService.lookupPartition(sourceBucket.bucketId(), request.sourceKey())
        );
        PartitionContext destinationContext = PartitionContext.fromPartition(
                metadataService.lookupPartition(destinationBucket.bucketId(), request.destinationKey())
        );
        GetObjectResult source = getObject(new GetObjectRequest(
                request.sourceBucketName(),
                request.sourceKey(),
                request.sourceVersionId(),
                null,
                null
        ), sourceContext);
        PutObjectResult copied = putObject(new PutObjectRequest(
                request.destinationBucketName(),
                request.destinationKey(),
                source.payload(),
                request.metadataOverride(),
                request.tagsOverride(),
                null,
                null,
                null,
                null,
                null,
                request.storageClass()
        ), destinationContext);
        return new CopyObjectResult(request.destinationBucketName(), request.destinationKey(), copied.versionId(), copied.etag());
    }

    public ListObjectsV2Response listObjectsV2(String bucketName,
                                               String prefix,
                                               String delimiter,
                                               int maxKeys,
                                               String continuationToken) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(bucketName);
        String effectivePrefix = prefix == null ? "" : prefix;
        String effectiveDelimiter = delimiter == null ? "" : delimiter;
        DecodedToken token = decodeToken(continuationToken);
        String afterKey = token == null ? null : token.lastKey();

        List<ObjectHead> scannedHeads = objectHeadRepository.rangeScanWithPrefix(
                bucket.bucketId(),
                effectivePrefix,
                afterKey,
                Math.max(normalizedMaxKeys(maxKeys) * 2, normalizedMaxKeys(maxKeys))
        );
        List<ObjectHead> contents = new ArrayList<>();
        LinkedHashSet<String> commonPrefixes = new LinkedHashSet<>();
        String nextContinuationToken = null;

        for (ObjectHead head : scannedHeads) {
            if (head.deletedCurrent()) {
                continue;
            }
            if (!effectiveDelimiter.isEmpty()) {
                String remainder = head.objectKey().substring(Math.min(effectivePrefix.length(), head.objectKey().length()));
                int delimiterIndex = remainder.indexOf(effectiveDelimiter);
                if (delimiterIndex >= 0) {
                    commonPrefixes.add(effectivePrefix + remainder.substring(0, delimiterIndex + effectiveDelimiter.length()));
                    nextContinuationToken = encodeToken(bucket.bucketId(), effectivePrefix, head.objectKey());
                    if (contents.size() + commonPrefixes.size() >= normalizedMaxKeys(maxKeys)) {
                        break;
                    }
                    continue;
                }
            }
            contents.add(head);
            nextContinuationToken = encodeToken(bucket.bucketId(), effectivePrefix, head.objectKey());
            if (contents.size() + commonPrefixes.size() >= normalizedMaxKeys(maxKeys)) {
                break;
            }
        }

        boolean truncated = scannedHeads.size() > contents.size();
        return new ListObjectsV2Response(
                bucketName,
                effectivePrefix,
                effectiveDelimiter,
                normalizedMaxKeys(maxKeys),
                truncated,
                continuationToken,
                truncated ? nextContinuationToken : null,
                contents,
                List.copyOf(commonPrefixes),
                contents.size()
        );
    }

    public ListObjectVersionsResult listObjectVersions(ListObjectVersionsRequest request) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        List<ObjectVersion> versions = new ArrayList<>();
        for (ObjectHead head : objectHeadRepository.rangeScanWithPrefix(bucket.bucketId(), request.prefix(), null, normalizedMaxKeys(request.maxKeys()))) {
            versions.addAll(versioningService.listVersionsForKey(bucket.bucketId(), head.objectKey()));
            if (versions.size() >= normalizedMaxKeys(request.maxKeys())) {
                break;
            }
        }
        List<ObjectVersion> limited = versions.stream().limit(normalizedMaxKeys(request.maxKeys())).toList();
        return new ListObjectVersionsResult(request.bucketName(), limited, versions.size() > limited.size(), null);
    }

    private ObjectVersion resolveVersion(String bucketId, String objectKey, String versionId) {
        if (versionId != null) {
            return objectVersionRepository.findByBucketKeyAndVersion(bucketId, objectKey, versionId)
                    .orElseThrow(() -> new NoSuchKeyException(objectKey));
        }
        ObjectHead head = objectHeadRepository.findByBucketAndKey(bucketId, objectKey)
                .orElseThrow(() -> new NoSuchKeyException(objectKey));
        if (head.deletedCurrent()) {
            throw new NoSuchKeyException(objectKey);
        }
        return objectVersionRepository.findByBucketKeyAndVersion(bucketId, objectKey, head.currentVersionId())
                .orElseThrow(() -> new NoSuchKeyException(objectKey));
    }

    private void rebuildCurrentHead(String bucketId, String objectKey) {
        List<ObjectVersion> versions = versioningService.listVersionsForKey(bucketId, objectKey).stream()
                .filter(version -> version.state() != ObjectVersionState.GC_ELIGIBLE)
                .toList();
        if (versions.isEmpty()) {
            objectHeadRepository.delete(bucketId, objectKey);
            return;
        }
        ObjectVersion latest = versions.get(0);
        objectHeadRepository.save(new ObjectHead(
                bucketId,
                objectKey,
                latest.versionId(),
                latest.deleteMarker(),
                latest.etag(),
                latest.checksumAlgorithm(),
                latest.checksumValue(),
                latest.sizeBytes(),
                latest.storageClass(),
                latest.createdHlc()
        ));
    }

    private void checkPreconditions(ObjectHead currentHead, PutObjectRequest request) {
        if (request.ifMatch() != null) {
            if (currentHead == null || !request.ifMatch().equals(currentHead.etag())) {
                throw new PreconditionFailedException("If-Match precondition failed");
            }
        }
        if (request.ifNoneMatch() != null && "*".equals(request.ifNoneMatch()) && currentHead != null && !currentHead.deletedCurrent()) {
            throw new PreconditionFailedException("If-None-Match precondition failed");
        }
    }

    private void publishChange(PartitionContext context,
                               String bucketId,
                               String objectKey,
                               String versionId,
                               OperationType operationType,
                               String manifestRef) {
        long sequence = shardSequences.computeIfAbsent(context.shardId(), ignored -> new AtomicLong()).incrementAndGet();
        changeLog.publish(new ChangeLogEntry(
                "cl-" + UUID.randomUUID(),
                bucketId,
                objectKey,
                versionId,
                operationType,
                manifestRef,
                null,
                System.currentTimeMillis(),
                context.shardId(),
                sequence
        ));
    }

    private int normalizedMaxKeys(int maxKeys) {
        if (maxKeys <= 0) {
            return 1_000;
        }
        return Math.min(maxKeys, 1_000);
    }

    private String encodeToken(String bucketId, String prefix, String lastKey) {
        String raw = bucketId + "|" + prefix + "|" + lastKey + "|" + System.currentTimeMillis();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    private DecodedToken decodeToken(String token) {
        if (token == null || token.isBlank()) {
            return null;
        }
        String raw = new String(Base64.getUrlDecoder().decode(token), StandardCharsets.UTF_8);
        String[] parts = raw.split("\\|", 4);
        if (parts.length < 3) {
            return null;
        }
        return new DecodedToken(parts[0], parts[1], parts[2]);
    }

    private record DecodedToken(String bucketId, String prefix, String lastKey) {}
}

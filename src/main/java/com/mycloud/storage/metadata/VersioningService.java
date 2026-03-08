package com.mycloud.storage.metadata;

import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.ObjectVersionBuilder;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.model.enums.VersioningState;
import com.mycloud.storage.repository.ObjectVersionRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

public final class VersioningService {

    private final ObjectVersionRepository objectVersionRepository;

    public VersioningService(ObjectVersionRepository objectVersionRepository) {
        this.objectVersionRepository = Objects.requireNonNull(objectVersionRepository, "objectVersionRepository must not be null");
    }

    public ObjectVersion createNewVersion(String bucketId,
                                          String objectKey,
                                          String manifestId,
                                          VersioningState versioningState) {
        return createCommittedVersion(
                bucketId,
                objectKey,
                manifestId,
                versioningState,
                Map.of(),
                Map.of(),
                null,
                null,
                null,
                null,
                0L,
                StorageClass.STANDARD,
                null
        );
    }

    public ObjectVersion createCommittedVersion(String bucketId,
                                                String objectKey,
                                                String manifestId,
                                                VersioningState versioningState,
                                                Map<String, String> metadata,
                                                Map<String, String> tags,
                                                String acl,
                                                String etag,
                                                ChecksumAlgorithm checksumAlgorithm,
                                                String checksumValue,
                                                long sizeBytes,
                                                StorageClass storageClass,
                                                String forcedVersionId) {
        String versionId = forcedVersionId != null ? forcedVersionId : nextVersionId(versioningState);
        ObjectVersionBuilder builder = new ObjectVersionBuilder()
                .bucketId(bucketId)
                .objectKey(objectKey)
                .versionId(versionId)
                .state(ObjectVersionState.COMMITTED)
                .manifestId(manifestId)
                .aclBlobOrRef(acl)
                .createdHlc(System.currentTimeMillis())
                .replicationStatus(ReplicationStatus.PENDING)
                .etag(etag)
                .checksum(checksumAlgorithm, checksumValue)
                .sizeBytes(sizeBytes)
                .storageClass(storageClass == null ? StorageClass.STANDARD : storageClass);
        if (metadata != null) {
            metadata.forEach(builder::putMetadata);
        }
        if (tags != null) {
            tags.forEach(builder::putTag);
        }
        ObjectVersion version = builder.build();
        objectVersionRepository.save(version);
        return version;
    }

    public ObjectVersion insertDeleteMarker(String bucketId, String objectKey) {
        ObjectVersion deleteMarker = new ObjectVersionBuilder()
                .bucketId(bucketId)
                .objectKey(objectKey)
                .versionId("delete-" + UUID.randomUUID())
                .state(ObjectVersionState.COMMITTED)
                .deleteMarker(true)
                .createdHlc(System.currentTimeMillis())
                .replicationStatus(ReplicationStatus.PENDING)
                .storageClass(StorageClass.STANDARD)
                .build();
        objectVersionRepository.save(deleteMarker);
        return deleteMarker;
    }

    public ObjectVersion getSpecificVersion(String bucketId, String objectKey, String versionId) {
        return objectVersionRepository.findByBucketKeyAndVersion(bucketId, objectKey, versionId)
                .orElseThrow(() -> new IllegalArgumentException(
                        "Version not found for bucketId=" + bucketId + ", objectKey=" + objectKey + ", versionId=" + versionId));
    }

    public List<ObjectVersion> listVersions(String bucketId, String prefix, int maxKeys) {
        return objectVersionRepository.findByState(bucketId, ObjectVersionState.COMMITTED).stream()
                .filter(version -> version.objectKey().startsWith(prefix == null ? "" : prefix))
                .sorted(Comparator.comparingLong(ObjectVersion::createdHlc).reversed())
                .limit(Math.max(0, maxKeys))
                .toList();
    }

    public List<ObjectVersion> listVersionsForKey(String bucketId, String objectKey) {
        return objectVersionRepository.findByBucketAndKey(bucketId, objectKey).stream()
                .sorted(Comparator.comparingLong(ObjectVersion::createdHlc).reversed())
                .toList();
    }

    public void markGcEligible(ObjectVersion version) {
        ObjectVersion updated = new ObjectVersion(
                version.bucketId(),
                version.objectKey(),
                version.versionId(),
                ObjectVersionState.GC_ELIGIBLE,
                version.manifestId(),
                version.deleteMarker(),
                version.metadataBlob(),
                version.tagsBlob(),
                version.aclBlobOrRef(),
                version.createdHlc(),
                version.sourceRegion(),
                version.replicationStatus(),
                version.etag(),
                version.checksumAlgorithm(),
                version.checksumValue(),
                version.sizeBytes(),
                version.storageClass(),
                version.sourceVersionId()
        );
        objectVersionRepository.save(updated);
    }

    public String nextVersionId(VersioningState versioningState) {
        if (versioningState == VersioningState.DISABLED || versioningState == VersioningState.SUSPENDED) {
            return "null-version-" + UUID.randomUUID();
        }
        return "version-" + UUID.randomUUID();
    }
}

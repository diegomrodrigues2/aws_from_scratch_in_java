package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.StorageClass;

import java.util.Map;
import java.util.Objects;

public record ObjectVersion(
        String bucketId,
        String objectKey,
        String versionId,
        ObjectVersionState state,
        String manifestId,
        boolean deleteMarker,
        Map<String, String> metadataBlob,
        Map<String, String> tagsBlob,
        String aclBlobOrRef,
        long createdHlc,
        String sourceRegion,
        ReplicationStatus replicationStatus,
        String etag,
        ChecksumAlgorithm checksumAlgorithm,
        String checksumValue,
        long sizeBytes,
        StorageClass storageClass,
        String sourceVersionId
) {
    public ObjectVersion {
        Objects.requireNonNull(bucketId, "bucketId must not be null");
        Objects.requireNonNull(objectKey, "objectKey must not be null");
        Objects.requireNonNull(versionId, "versionId must not be null");
        Objects.requireNonNull(state, "state must not be null");
        metadataBlob = metadataBlob == null ? Map.of() : Map.copyOf(metadataBlob);
        tagsBlob = tagsBlob == null ? Map.of() : Map.copyOf(tagsBlob);
        replicationStatus = replicationStatus == null ? ReplicationStatus.PENDING : replicationStatus;
        storageClass = storageClass == null ? StorageClass.STANDARD : storageClass;
    }
}

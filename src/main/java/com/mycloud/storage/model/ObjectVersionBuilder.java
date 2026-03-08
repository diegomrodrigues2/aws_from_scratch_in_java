package com.mycloud.storage.model;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.StorageClass;

import java.util.LinkedHashMap;
import java.util.Map;

public final class ObjectVersionBuilder {

    private String bucketId;
    private String objectKey;
    private String versionId;
    private ObjectVersionState state = ObjectVersionState.PREPARED;
    private String manifestId;
    private boolean deleteMarker;
    private final Map<String, String> metadataBlob = new LinkedHashMap<>();
    private final Map<String, String> tagsBlob = new LinkedHashMap<>();
    private String aclBlobOrRef;
    private long createdHlc;
    private String sourceRegion;
    private ReplicationStatus replicationStatus = ReplicationStatus.PENDING;
    private String etag;
    private ChecksumAlgorithm checksumAlgorithm;
    private String checksumValue;
    private long sizeBytes;
    private StorageClass storageClass = StorageClass.STANDARD;
    private String sourceVersionId;

    public ObjectVersionBuilder bucketId(String bucketId) {
        this.bucketId = bucketId;
        return this;
    }

    public ObjectVersionBuilder objectKey(String objectKey) {
        this.objectKey = objectKey;
        return this;
    }

    public ObjectVersionBuilder versionId(String versionId) {
        this.versionId = versionId;
        return this;
    }

    public ObjectVersionBuilder state(ObjectVersionState state) {
        this.state = state;
        return this;
    }

    public ObjectVersionBuilder manifestId(String manifestId) {
        this.manifestId = manifestId;
        return this;
    }

    public ObjectVersionBuilder deleteMarker(boolean deleteMarker) {
        this.deleteMarker = deleteMarker;
        return this;
    }

    public ObjectVersionBuilder putMetadata(String key, String value) {
        this.metadataBlob.put(key, value);
        return this;
    }

    public ObjectVersionBuilder putTag(String key, String value) {
        this.tagsBlob.put(key, value);
        return this;
    }

    public ObjectVersionBuilder aclBlobOrRef(String aclBlobOrRef) {
        this.aclBlobOrRef = aclBlobOrRef;
        return this;
    }

    public ObjectVersionBuilder createdHlc(long createdHlc) {
        this.createdHlc = createdHlc;
        return this;
    }

    public ObjectVersionBuilder sourceRegion(String sourceRegion) {
        this.sourceRegion = sourceRegion;
        return this;
    }

    public ObjectVersionBuilder replicationStatus(ReplicationStatus replicationStatus) {
        this.replicationStatus = replicationStatus;
        return this;
    }

    public ObjectVersionBuilder etag(String etag) {
        this.etag = etag;
        return this;
    }

    public ObjectVersionBuilder checksum(ChecksumAlgorithm algorithm, String value) {
        this.checksumAlgorithm = algorithm;
        this.checksumValue = value;
        return this;
    }

    public ObjectVersionBuilder sizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
        return this;
    }

    public ObjectVersionBuilder storageClass(StorageClass storageClass) {
        this.storageClass = storageClass;
        return this;
    }

    public ObjectVersionBuilder sourceVersionId(String sourceVersionId) {
        this.sourceVersionId = sourceVersionId;
        return this;
    }

    public ObjectVersion build() {
        return new ObjectVersion(
                bucketId,
                objectKey,
                versionId,
                state,
                manifestId,
                deleteMarker,
                metadataBlob,
                tagsBlob,
                aclBlobOrRef,
                createdHlc,
                sourceRegion,
                replicationStatus,
                etag,
                checksumAlgorithm,
                checksumValue,
                sizeBytes,
                storageClass,
                sourceVersionId
        );
    }
}

package com.mycloud.storage.repository;

import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.enums.ObjectVersionState;

import java.util.List;
import java.util.Optional;

public interface ObjectVersionRepository {
    Optional<ObjectVersion> findByBucketKeyAndVersion(String bucketId, String objectKey, String versionId);
    List<ObjectVersion> findByBucketAndKey(String bucketId, String objectKey);
    List<ObjectVersion> findByState(String bucketId, ObjectVersionState state);
    void save(ObjectVersion version);
    void delete(String bucketId, String objectKey, String versionId);
}

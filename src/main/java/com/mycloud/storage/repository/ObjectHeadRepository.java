package com.mycloud.storage.repository;

import com.mycloud.storage.model.ObjectHead;

import java.util.List;
import java.util.Optional;

public interface ObjectHeadRepository {
    Optional<ObjectHead> findByBucketAndKey(String bucketId, String objectKey);
    List<ObjectHead> rangeScan(String bucketId, String startKey, String endKey, int limit);
    List<ObjectHead> rangeScanWithPrefix(String bucketId, String prefix, String afterKey, int limit);
    void save(ObjectHead head);
    void delete(String bucketId, String objectKey);
    long countByBucket(String bucketId);
}

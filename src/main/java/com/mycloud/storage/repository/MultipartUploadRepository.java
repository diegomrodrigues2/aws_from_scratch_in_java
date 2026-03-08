package com.mycloud.storage.repository;

import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.enums.MultipartUploadState;

import java.util.List;
import java.util.Optional;

public interface MultipartUploadRepository {
    Optional<MultipartUpload> findById(String uploadId);
    List<MultipartUpload> findByBucket(String bucketId);
    List<MultipartUpload> findByState(MultipartUploadState state);
    void save(MultipartUpload upload);
    void delete(String uploadId);
}

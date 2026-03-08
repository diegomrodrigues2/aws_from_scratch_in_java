package com.mycloud.storage.repository;

import com.mycloud.storage.model.MultipartPart;

import java.util.List;
import java.util.Optional;

public interface MultipartPartRepository {
    Optional<MultipartPart> findByUploadAndPart(String uploadId, int partNumber);
    List<MultipartPart> findByUpload(String uploadId);
    void save(MultipartPart part);
    void deleteByUpload(String uploadId);
}

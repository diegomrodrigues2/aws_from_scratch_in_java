package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.enums.MultipartUploadState;
import com.mycloud.storage.repository.MultipartUploadRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryMultipartUploadRepository implements MultipartUploadRepository {

    private final ConcurrentHashMap<String, MultipartUpload> store = new ConcurrentHashMap<>();

    @Override
    public Optional<MultipartUpload> findById(String uploadId) {
        return Optional.ofNullable(store.get(uploadId));
    }

    @Override
    public List<MultipartUpload> findByBucket(String bucketId) {
        return store.values().stream()
                .filter(upload -> upload.bucketId().equals(bucketId))
                .sorted(Comparator.comparingLong(MultipartUpload::initiatedAt))
                .toList();
    }

    @Override
    public List<MultipartUpload> findByState(MultipartUploadState state) {
        return store.values().stream()
                .filter(upload -> upload.state() == state)
                .sorted(Comparator.comparingLong(MultipartUpload::initiatedAt))
                .toList();
    }

    @Override
    public void save(MultipartUpload upload) {
        store.put(upload.uploadId(), upload);
    }

    @Override
    public void delete(String uploadId) {
        store.remove(uploadId);
    }
}

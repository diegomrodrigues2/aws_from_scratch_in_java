package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.repository.MultipartPartRepository;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

public final class InMemoryMultipartPartRepository implements MultipartPartRepository {

    private final ConcurrentHashMap<String, MultipartPart> store = new ConcurrentHashMap<>();

    @Override
    public Optional<MultipartPart> findByUploadAndPart(String uploadId, int partNumber) {
        return Optional.ofNullable(store.get(key(uploadId, partNumber)));
    }

    @Override
    public List<MultipartPart> findByUpload(String uploadId) {
        return store.values().stream()
                .filter(part -> part.uploadId().equals(uploadId))
                .sorted(Comparator.comparingInt(MultipartPart::partNumber))
                .toList();
    }

    @Override
    public void save(MultipartPart part) {
        store.put(key(part.uploadId(), part.partNumber()), part);
    }

    @Override
    public void deleteByUpload(String uploadId) {
        store.keySet().removeIf(key -> key.startsWith(uploadId + "|"));
    }

    private String key(String uploadId, int partNumber) {
        return uploadId + "|" + partNumber;
    }
}

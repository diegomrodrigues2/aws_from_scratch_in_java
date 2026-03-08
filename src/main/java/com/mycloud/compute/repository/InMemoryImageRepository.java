package com.mycloud.compute.repository;

import com.mycloud.compute.storage.Image;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory, thread-safe implementation of {@link ImageRepository}.
 * Uses ConcurrentHashMap for O(1) lookup by imageId.
 * Requirements: 6.7
 */
public final class InMemoryImageRepository implements ImageRepository {

    private final ConcurrentHashMap<String, Image> store = new ConcurrentHashMap<>();

    @Override
    public Optional<Image> findById(String imageId) {
        return Optional.ofNullable(store.get(imageId));
    }

    @Override
    public List<Image> findByOwnerId(String ownerId) {
        return store.values().stream()
                .filter(img -> img.ownerId().equals(ownerId))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<Image> findByArchitecture(String architecture) {
        return store.values().stream()
                .filter(img -> img.architecture().equals(architecture))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void save(Image image) {
        store.put(image.imageId(), image);
    }

    @Override
    public void delete(String imageId) {
        store.remove(imageId);
    }
}

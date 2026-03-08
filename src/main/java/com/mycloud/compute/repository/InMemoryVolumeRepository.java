package com.mycloud.compute.repository;

import com.mycloud.compute.storage.Volume;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory, thread-safe implementation of {@link VolumeRepository}.
 * Uses ConcurrentHashMap for O(1) lookup by volumeId.
 * Requirements: 6.2
 */
public final class InMemoryVolumeRepository implements VolumeRepository {

    private final ConcurrentHashMap<String, Volume> store = new ConcurrentHashMap<>();

    @Override
    public Optional<Volume> findById(String volumeId) {
        return Optional.ofNullable(store.get(volumeId));
    }

    @Override
    public List<Volume> findByAccountId(String accountId) {
        return store.values().stream()
                .filter(v -> v.accountId().equals(accountId))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<Volume> findByInstanceId(String instanceId) {
        return store.values().stream()
                .filter(v -> instanceId.equals(v.attachedInstanceId()))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<Volume> findByAvailabilityZone(String availabilityZone) {
        return store.values().stream()
                .filter(v -> v.availabilityZone().equals(availabilityZone))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void save(Volume volume) {
        store.put(volume.volumeId(), volume);
    }

    @Override
    public void delete(String volumeId) {
        store.remove(volumeId);
    }
}

package com.mycloud.compute.repository;

import com.mycloud.compute.placement.HostCandidate;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Thread-safe in-memory implementation of {@link HostRepository}.
 * Uses {@link ConcurrentHashMap} keyed by hostId for O(1) lookup.
 * Requirements: 12.1
 */
public final class InMemoryHostRepository implements HostRepository {

    private final ConcurrentHashMap<String, HostCandidate> store = new ConcurrentHashMap<>();

    @Override
    public Optional<HostCandidate> findById(String hostId) {
        return Optional.ofNullable(store.get(hostId));
    }

    @Override
    public List<HostCandidate> findByAvailabilityZone(String availabilityZone) {
        return store.values().stream()
                .filter(h -> availabilityZone.equals(h.availabilityZone()))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<HostCandidate> findAll() {
        return store.values().stream()
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void save(HostCandidate host) {
        store.put(host.hostId(), host);
    }

    @Override
    public void delete(String hostId) {
        store.remove(hostId);
    }
}

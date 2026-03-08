package com.mycloud.compute.repository;

import com.mycloud.compute.admission.LaunchRequest;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory, thread-safe implementation of {@link LaunchRequestRepository}.
 * Uses ConcurrentHashMap for O(1) lookup by requestId.
 * Requirements: 1.4
 */
public final class InMemoryLaunchRequestRepository implements LaunchRequestRepository {

    private final ConcurrentHashMap<String, LaunchRequest> store = new ConcurrentHashMap<>();

    @Override
    public Optional<LaunchRequest> findById(String requestId) {
        return Optional.ofNullable(store.get(requestId));
    }

    @Override
    public List<LaunchRequest> findByAccountAndRegion(String accountId, String region) {
        return store.values().stream()
                .filter(r -> r.accountId().equals(accountId) && r.region().equals(region))
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void save(LaunchRequest request) {
        store.put(request.requestId(), request);
    }

    @Override
    public void delete(String requestId) {
        store.remove(requestId);
    }
}

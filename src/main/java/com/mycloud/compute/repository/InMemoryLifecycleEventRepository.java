package com.mycloud.compute.repository;

import com.mycloud.compute.lifecycle.LifecycleEvent;

import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Thread-safe append-only in-memory implementation of {@link LifecycleEventRepository}.
 * Uses {@link ConcurrentHashMap} with {@link CopyOnWriteArrayList} per instanceId.
 * {@link #findByInstanceId} returns events sorted by timestamp ascending.
 * Requirements: 2.7
 */
public final class InMemoryLifecycleEventRepository implements LifecycleEventRepository {

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<LifecycleEvent>> store =
            new ConcurrentHashMap<>();

    @Override
    public void append(LifecycleEvent event) {
        store.computeIfAbsent(event.instanceId(), k -> new CopyOnWriteArrayList<>())
             .add(event);
    }

    @Override
    public List<LifecycleEvent> findByInstanceId(String instanceId) {
        CopyOnWriteArrayList<LifecycleEvent> events = store.get(instanceId);
        if (events == null) {
            return List.of();
        }
        return events.stream()
                .sorted(Comparator.comparingLong(LifecycleEvent::timestamp))
                .collect(Collectors.toUnmodifiableList());
    }
}

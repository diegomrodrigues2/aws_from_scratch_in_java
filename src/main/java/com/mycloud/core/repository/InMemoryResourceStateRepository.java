package com.mycloud.core.repository;

import com.mycloud.core.identity.URN;
import com.mycloud.core.resource.StateTransitionEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * In-memory implementation of {@link ResourceStateRepository}.
 * Thread-safe: uses {@link ConcurrentHashMap} with {@link CopyOnWriteArrayList}
 * to maintain insertion-ordered history per resource.
 */
public final class InMemoryResourceStateRepository implements ResourceStateRepository {

    private final ConcurrentHashMap<URN, CopyOnWriteArrayList<StateTransitionEvent>> store =
            new ConcurrentHashMap<>();

    @Override
    public void save(StateTransitionEvent event) {
        store.computeIfAbsent(event.resourceUrn(), k -> new CopyOnWriteArrayList<>())
             .add(event);
    }

    @Override
    public List<StateTransitionEvent> findByUrn(URN resourceUrn) {
        List<StateTransitionEvent> events = store.get(resourceUrn);
        if (events == null) {
            return Collections.emptyList();
        }
        return Collections.unmodifiableList(new ArrayList<>(events));
    }
}

package com.mycloud.compute.repository;

import com.mycloud.compute.lifecycle.LifecycleEvent;

import java.util.List;

/**
 * Append-only persistence contract for {@link LifecycleEvent} entities.
 * Events are never updated or deleted after being appended.
 * Requirements: 2.7
 */
public interface LifecycleEventRepository {

    /** Appends a lifecycle event. Never updates an existing event. */
    void append(LifecycleEvent event);

    /** Returns all lifecycle events for the given instance, ordered by timestamp ascending. */
    List<LifecycleEvent> findByInstanceId(String instanceId);
}

package com.mycloud.compute.lifecycle;

/**
 * Observer (GoF) for instance lifecycle state transitions.
 * Implementations: MeteringService, HealthMonitor, Orchestrator.
 * Requirements: 2.8, 9.4, 14.4
 */
public interface LifecycleObserver {
    void onLifecycleEvent(LifecycleEvent event);
}

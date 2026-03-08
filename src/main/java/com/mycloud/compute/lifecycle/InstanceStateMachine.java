package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.repository.LifecycleEventRepository;

import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Core state machine for the instance lifecycle.
 * Applies the State (GoF) pattern via {@link InstanceStateHandler} and the
 * Observer (GoF) pattern via {@link LifecycleObserver}.
 *
 * Valid transitions:
 *   PENDING       → RUNNING, SHUTTING_DOWN
 *   RUNNING       → STOPPING, SHUTTING_DOWN
 *   STOPPING      → STOPPED
 *   STOPPED       → PENDING (restart), SHUTTING_DOWN
 *   SHUTTING_DOWN → TERMINATED
 *   TERMINATED    → (none — terminal state)
 *
 * Requirements: 2.2, 2.3, 2.4, 2.5, 2.7, 2.8, 2.9, 2.10, 14.3
 */
public class InstanceStateMachine {

    private final Map<InstanceState, InstanceStateHandler> handlers;
    private final CopyOnWriteArrayList<LifecycleObserver> observers;
    private final LifecycleEventRepository repository;

    public InstanceStateMachine(LifecycleEventRepository repository) {
        this.repository = repository;
        this.observers = new CopyOnWriteArrayList<>();

        Map<InstanceState, InstanceStateHandler> map = new EnumMap<>(InstanceState.class);
        map.put(InstanceState.PENDING,       new PendingStateHandler());
        map.put(InstanceState.RUNNING,       new RunningStateHandler());
        map.put(InstanceState.STOPPING,      new StoppingStateHandler());
        map.put(InstanceState.STOPPED,       new StoppedStateHandler());
        map.put(InstanceState.SHUTTING_DOWN, new ShuttingDownStateHandler());
        map.put(InstanceState.TERMINATED,    new TerminatedStateHandler());
        this.handlers = Map.copyOf(map);
    }

    /**
     * Executes a state transition on the given instance.
     *
     * @param instance    the aggregate whose state will be mutated
     * @param targetState the desired next state
     * @param reason      human-readable reason for the transition (for audit)
     * @throws InvalidInstanceTransitionException if the transition is not allowed
     */
    public void transition(InstanceAggregate instance,
                           InstanceState targetState,
                           String reason) {
        InstanceState currentState = instance.getState();
        InstanceStateHandler currentHandler = handlers.get(currentState);

        if (!currentHandler.allowedTransitions().contains(targetState)) {
            throw new InvalidInstanceTransitionException(
                    instance.getInstanceId().getValue(), currentState, targetState);
        }

        currentHandler.onExit(instance);

        InstanceState previousState = currentState;
        instance.setState(targetState);

        handlers.get(targetState).onEnter(instance);

        LifecycleEvent event = new LifecycleEvent(
                UUID.randomUUID().toString(),
                instance.getInstanceId().getValue(),
                previousState,
                targetState,
                System.currentTimeMillis(),
                reason
        );

        repository.append(event);

        for (LifecycleObserver observer : observers) {
            observer.onLifecycleEvent(event);
        }
    }

    /**
     * Returns the ordered, immutable history of lifecycle events for an instance.
     *
     * @param instanceId the instance identifier string
     * @return list of events ordered by timestamp ascending
     */
    public List<LifecycleEvent> getHistory(String instanceId) {
        return repository.findByInstanceId(instanceId);
    }

    /** Registers an observer to be notified on every successful transition. */
    public void addObserver(LifecycleObserver observer) {
        observers.add(observer);
    }

    /** Removes a previously registered observer. */
    public void removeObserver(LifecycleObserver observer) {
        observers.remove(observer);
    }
}

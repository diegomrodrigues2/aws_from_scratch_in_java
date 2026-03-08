package com.mycloud.core.resource;

import com.mycloud.core.identity.URN;
import com.mycloud.core.repository.ResourceStateRepository;

import java.util.Collections;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Controls lifecycle state transitions for {@link CloudResource} instances.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Validate that a requested transition is allowed by the current state handler (Req 9.2, 9.4).</li>
 *   <li>Update the resource state and emit a {@link StateTransitionEvent} (Req 9.3).</li>
 *   <li>Persist the ordered transition history via {@link ResourceStateRepository} (Req 9.6).</li>
 *   <li>Notify registered {@link StateTransitionObserver}s (Req 9.8, 14.5).</li>
 * </ul>
 *
 * <p>Uses the State Pattern (Req 14.4): each state delegates allowed-transition logic
 * to its own {@link ResourceStateHandler}.
 */
public class ResourceStateMachine {

    private final Map<ResourceState, ResourceStateHandler> handlers;
    private final CopyOnWriteArrayList<StateTransitionObserver> observers;
    private final ResourceStateRepository repository;

    public ResourceStateMachine(ResourceStateRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
        this.observers = new CopyOnWriteArrayList<>();
        this.handlers = buildHandlers();
    }

    private static Map<ResourceState, ResourceStateHandler> buildHandlers() {
        Map<ResourceState, ResourceStateHandler> map = new EnumMap<>(ResourceState.class);
        map.put(ResourceState.PROVISIONING, new ProvisioningStateHandler());
        map.put(ResourceState.ACTIVE, new ActiveStateHandler());
        map.put(ResourceState.DELETING, new DeletingStateHandler());
        map.put(ResourceState.FAILED, new FailedStateHandler());
        return Collections.unmodifiableMap(map);
    }

    /**
     * Attempts to transition {@code resource} to {@code targetState}.
     *
     * @throws InvalidTransitionException if the transition is not allowed from the current state
     */
    public void transition(CloudResource resource, ResourceState targetState)
            throws InvalidTransitionException {

        Objects.requireNonNull(resource, "resource must not be null");
        Objects.requireNonNull(targetState, "targetState must not be null");

        ResourceState currentState = resource.getState();
        ResourceStateHandler currentHandler = handlers.get(currentState);

        if (!currentHandler.allowedTransitions().contains(targetState)) {
            throw new InvalidTransitionException(currentState, targetState);
        }

        currentHandler.onExit(resource);
        resource.setState(targetState);
        handlers.get(targetState).onEnter(resource);

        StateTransitionEvent event = new StateTransitionEvent(
                resource.getUrn(), currentState, targetState, System.currentTimeMillis());

        repository.save(event);
        notifyObservers(event);
    }

    /**
     * Returns the ordered history of all transitions for the given resource URN.
     */
    public List<StateTransitionEvent> getHistory(URN resourceUrn) {
        return repository.findByUrn(resourceUrn);
    }

    /** Registers an observer to be notified on every successful transition. */
    public void addObserver(StateTransitionObserver observer) {
        observers.add(Objects.requireNonNull(observer, "observer must not be null"));
    }

    private void notifyObservers(StateTransitionEvent event) {
        for (StateTransitionObserver observer : observers) {
            observer.onTransition(event);
        }
    }
}

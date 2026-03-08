package com.mycloud.storage.controlplane.state;

import com.mycloud.storage.model.enums.BucketStatus;

import java.util.Objects;

public final class BucketStateMachine {

    private BucketState currentState;

    public BucketStateMachine(BucketState initialState) {
        this.currentState = Objects.requireNonNull(initialState, "initialState must not be null");
    }

    public void transitionTo(BucketState newState) {
        this.currentState = Objects.requireNonNull(newState, "newState must not be null");
    }

    public BucketStatus getStatus() {
        return currentState.getStatus();
    }

    public boolean allowsOperations() {
        return currentState.allowsOperations();
    }

    public void onCreateCompleted() {
        currentState.onCreateCompleted(this);
    }

    public void onDeleteRequested() {
        currentState.onDeleteRequested(this);
    }

    public void onDeleteCompleted() {
        currentState.onDeleteCompleted(this);
    }
}

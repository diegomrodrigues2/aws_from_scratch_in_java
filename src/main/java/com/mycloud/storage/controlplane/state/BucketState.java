package com.mycloud.storage.controlplane.state;

import com.mycloud.storage.model.enums.BucketStatus;

public interface BucketState {
    BucketStatus getStatus();

    default void onCreateCompleted(BucketStateMachine context) {
        throw new IllegalStateException("Create completion is not allowed in state " + getStatus());
    }

    default void onDeleteRequested(BucketStateMachine context) {
        throw new IllegalStateException("Delete request is not allowed in state " + getStatus());
    }

    default void onDeleteCompleted(BucketStateMachine context) {
        throw new IllegalStateException("Delete completion is not allowed in state " + getStatus());
    }

    default boolean allowsOperations() {
        return false;
    }
}

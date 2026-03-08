package com.mycloud.storage.controlplane.state;

import com.mycloud.storage.model.enums.BucketStatus;

public final class ActiveState implements BucketState {
    @Override
    public BucketStatus getStatus() {
        return BucketStatus.ACTIVE;
    }

    @Override
    public void onDeleteRequested(BucketStateMachine context) {
        context.transitionTo(new DeletingState());
    }

    @Override
    public boolean allowsOperations() {
        return true;
    }
}

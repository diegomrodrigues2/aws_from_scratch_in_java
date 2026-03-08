package com.mycloud.storage.controlplane.state;

import com.mycloud.storage.model.enums.BucketStatus;

public final class DeletingState implements BucketState {
    @Override
    public BucketStatus getStatus() {
        return BucketStatus.DELETING;
    }

    @Override
    public void onDeleteCompleted(BucketStateMachine context) {
        context.transitionTo(this);
    }
}

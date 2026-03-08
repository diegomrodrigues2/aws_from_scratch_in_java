package com.mycloud.storage.controlplane.state;

import com.mycloud.storage.model.enums.BucketStatus;

public final class CreatingState implements BucketState {
    @Override
    public BucketStatus getStatus() {
        return BucketStatus.CREATING;
    }

    @Override
    public void onCreateCompleted(BucketStateMachine context) {
        context.transitionTo(new ActiveState());
    }
}

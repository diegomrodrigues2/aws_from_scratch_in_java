package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.InstanceAggregate;
import java.util.Set;

/**
 * State handler for {@link InstanceState#RUNNING}.
 * Allowed transitions: STOPPING (graceful stop), SHUTTING_DOWN (forced termination).
 */
public class RunningStateHandler implements InstanceStateHandler {

    private static final Set<InstanceState> ALLOWED =
            Set.of(InstanceState.STOPPING, InstanceState.SHUTTING_DOWN);

    @Override
    public Set<InstanceState> allowedTransitions() {
        return ALLOWED;
    }

    @Override
    public void onEnter(InstanceAggregate instance) {
        // hook for future extension
    }

    @Override
    public void onExit(InstanceAggregate instance) {
        // hook for future extension
    }
}

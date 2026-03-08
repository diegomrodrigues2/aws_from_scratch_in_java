package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.InstanceAggregate;
import java.util.Set;

/**
 * State handler for {@link InstanceState#STOPPING}.
 * Allowed transitions: STOPPED (stop completes successfully).
 */
public class StoppingStateHandler implements InstanceStateHandler {

    private static final Set<InstanceState> ALLOWED = Set.of(InstanceState.STOPPED);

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

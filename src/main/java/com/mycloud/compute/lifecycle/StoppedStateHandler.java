package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.InstanceAggregate;
import java.util.Set;

/**
 * State handler for {@link InstanceState#STOPPED}.
 * Allowed transitions: PENDING (restart), SHUTTING_DOWN (terminate from stopped).
 */
public class StoppedStateHandler implements InstanceStateHandler {

    private static final Set<InstanceState> ALLOWED =
            Set.of(InstanceState.PENDING, InstanceState.SHUTTING_DOWN);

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

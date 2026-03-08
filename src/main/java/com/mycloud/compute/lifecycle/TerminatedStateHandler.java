package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.InstanceAggregate;
import java.util.Set;

/**
 * State handler for {@link InstanceState#TERMINATED}.
 * Terminal state — no further transitions are permitted.
 */
public class TerminatedStateHandler implements InstanceStateHandler {

    @Override
    public Set<InstanceState> allowedTransitions() {
        return Set.of();
    }

    @Override
    public void onEnter(InstanceAggregate instance) {
        // hook for future extension
    }

    @Override
    public void onExit(InstanceAggregate instance) {
        // hook for future extension — never called in practice (terminal state)
    }
}

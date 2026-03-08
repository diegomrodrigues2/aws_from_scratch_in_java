package com.mycloud.compute.lifecycle;

import com.mycloud.compute.instance.InstanceAggregate;
import java.util.Set;

/**
 * State (GoF) interface for lifecycle-state-specific behaviour.
 * Each concrete handler encapsulates the allowed transitions and
 * optional entry/exit hooks for one state in the instance lifecycle.
 */
public interface InstanceStateHandler {

    /** States to which a transition is permitted from this state. */
    Set<InstanceState> allowedTransitions();

    /** Hook invoked when the instance enters this state. No-op by default. */
    void onEnter(InstanceAggregate instance);

    /** Hook invoked when the instance exits this state. No-op by default. */
    void onExit(InstanceAggregate instance);
}

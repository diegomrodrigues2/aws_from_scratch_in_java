package com.mycloud.vpc.control;

/**
 * Observer for topology change events emitted by VpcService.
 *
 * <p>Implement this interface to react to attachment and subnet topology changes
 * (e.g. compute module updating its ENI state, triggering recompilation, etc.).
 *
 * <p>Requirements: 10.6
 */
public interface TopologyEventObserver {
    void onTopologyEvent(TopologyEvent event);
}

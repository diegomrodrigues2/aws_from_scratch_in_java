package com.mycloud.compute.instance;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Aggregate Root for a compute instance (DDD).
 * Composed of ComputeComponent, NetworkComponent, StorageComponent and ContextComponent.
 * All mutations pass through the aggregate root.
 * Constructed exclusively via {@link InstanceAggregateBuilder}.
 * Requirements: 10.1, 10.2, 10.6
 */
public final class InstanceAggregate {

    private final InstanceId instanceId;
    private final String accountId;
    private final String region;
    private final String availabilityZone;
    private InstanceState state;
    private final ComputeComponent compute;
    private final NetworkComponent network;
    private final StorageComponent storage;
    private final ContextComponent context;
    private final Map<String, String> tags;
    private final List<LifecycleEvent> lifecycleHistory;
    private final long createdAt;

    /** Package-private: constructed only by InstanceAggregateBuilder. */
    InstanceAggregate(InstanceAggregateBuilder builder) {
        this.instanceId = builder.instanceId;
        this.accountId = builder.accountId;
        this.region = builder.region;
        this.availabilityZone = builder.availabilityZone;
        this.state = InstanceState.PENDING;
        this.compute = builder.compute;
        this.network = builder.network;
        this.storage = builder.storage;
        this.context = builder.context;
        this.tags = Map.copyOf(builder.tags != null ? builder.tags : Map.of());
        this.lifecycleHistory = new ArrayList<>();
        this.createdAt = builder.createdAt > 0 ? builder.createdAt : System.currentTimeMillis();
    }

    // ── Accessors ────────────────────────────────────────────────────────────

    public InstanceId getInstanceId() { return instanceId; }
    public String getAccountId() { return accountId; }
    public String getRegion() { return region; }
    public String getAvailabilityZone() { return availabilityZone; }
    public InstanceState getState() { return state; }
    public ComputeComponent getCompute() { return compute; }
    public NetworkComponent getNetwork() { return network; }
    public StorageComponent getStorage() { return storage; }
    public ContextComponent getContext() { return context; }
    public Map<String, String> getTags() { return tags; }
    public long getCreatedAt() { return createdAt; }

    /**
     * Convenience accessor kept for repository backward-compatibility.
     * Returns the VPC ID from the primary ENI.
     */
    public String getVpcId() {
        return network.getPrimaryEni().vpcId();
    }

    /** Immutable view of the lifecycle history. */
    public List<LifecycleEvent> getLifecycleHistory() {
        return Collections.unmodifiableList(lifecycleHistory);
    }

    // ── Mutations (all go through the aggregate root) ────────────────────────

    /**
     * Updates the instance state. Called by InstanceStateMachine after
     * validating the transition.
     */
    public void setState(InstanceState newState) {
        this.state = Objects.requireNonNull(newState, "newState must not be null");
    }

    /**
     * Appends a LifecycleEvent to the immutable history log.
     * Called by InstanceStateMachine after a successful transition.
     */
    public void recordLifecycleEvent(LifecycleEvent event) {
        lifecycleHistory.add(Objects.requireNonNull(event, "event must not be null"));
    }

    // ── Projection ───────────────────────────────────────────────────────────

    /**
     * Returns a consolidated, read-only snapshot of the instance state.
     * Requirement 10.6
     */
    public InstanceSummary toSummary() {
        return new InstanceSummary(
                instanceId.getValue(),
                accountId,
                region,
                availabilityZone,
                state,
                compute.getInstanceType().typeId(),
                compute.getVCPUs(),
                compute.getMemoryMB(),
                network.getPrimaryEni().privateIpAddress(),
                network.getPrimaryEni().publicIpAddress(),
                tags,
                createdAt
        );
    }

    @Override
    public String toString() {
        return "InstanceAggregate{id=" + instanceId + ", state=" + state
                + ", az=" + availabilityZone + "}";
    }
}

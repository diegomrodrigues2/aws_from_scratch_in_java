package com.mycloud.compute.api;

import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.core.identity.Principal;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Command (GoF) that encapsulates the DescribeInstanceStatus operation.
 *
 * <p>Returns health status and observed state for the requested instances.
 * Uses O(1) lookup per instance ID via the repository.
 *
 * <p>Requirements: 11.8, NF-1.1, NF-1.2
 */
public final class DescribeInstanceStatusCommand implements ComputeCommand<List<InstanceStatus>> {

    private final List<String> instanceIds;
    private final Map<String, ObservedInstanceState> observedStates;
    private final InstanceRepository instanceRepository;
    private final CommandContext context;

    public DescribeInstanceStatusCommand(List<String> instanceIds,
                                         Map<String, ObservedInstanceState> observedStates,
                                         InstanceRepository instanceRepository,
                                         Principal principal) {
        this.instanceIds = instanceIds != null ? List.copyOf(instanceIds) : List.of();
        this.observedStates = observedStates != null ? Map.copyOf(observedStates) : Map.of();
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.context = CommandContext.of(
                Objects.requireNonNull(principal, "principal must not be null"),
                Map.of("instanceIds", this.instanceIds));
    }

    @Override
    public String actionName() { return "DescribeInstanceStatus"; }

    /**
     * Returns health status for each requested instance.
     * Uses O(1) lookup per ID. Instances not found are silently skipped.
     *
     * @return unmodifiable list of instance status records
     */
    @Override
    public List<InstanceStatus> execute() {
        List<String> idsToQuery = instanceIds.isEmpty()
                ? List.copyOf(observedStates.keySet())
                : instanceIds;

        List<InstanceStatus> results = new ArrayList<>();
        for (String id : idsToQuery) {
            instanceRepository.findById(InstanceId.of(id)).ifPresent(instance ->
                    results.add(toInstanceStatus(instance, observedStates.get(id)))
            );
        }
        return List.copyOf(results);
    }

    @Override
    public CommandContext getContext() { return context; }

    private InstanceStatus toInstanceStatus(InstanceAggregate instance,
                                             ObservedInstanceState observed) {
        if (observed == null) {
            return new InstanceStatus(
                    instance.getInstanceId().getValue(),
                    instance.getState(),
                    "UNKNOWN",
                    0L,
                    null,
                    false,
                    0L
            );
        }
        return new InstanceStatus(
                instance.getInstanceId().getValue(),
                instance.getState(),
                observed.health(),
                observed.appliedVersion(),
                observed.error(),
                observed.errorIsTransient(),
                observed.timestamp()
        );
    }
}

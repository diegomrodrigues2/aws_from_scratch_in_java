package com.mycloud.compute.api;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.core.identity.Principal;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Command (GoF) that encapsulates the StopInstances operation.
 * Transitions each instance: RUNNING → STOPPING → STOPPED.
 * Rejects instances not in RUNNING state with a descriptive error.
 * Requirements: 11.4, 11.10
 */
public final class StopInstancesCommand implements ComputeCommand<List<String>> {

    private final List<String> instanceIds;
    private final InstanceRepository instanceRepository;
    private final InstanceStateMachine stateMachine;
    private final PolicyEnforcementPoint pep;
    private final CommandContext context;

    public StopInstancesCommand(List<String> instanceIds,
                                InstanceRepository instanceRepository,
                                InstanceStateMachine stateMachine,
                                Principal principal) {
        this(instanceIds, instanceRepository, stateMachine, principal, null);
    }

    public StopInstancesCommand(List<String> instanceIds,
                                InstanceRepository instanceRepository,
                                InstanceStateMachine stateMachine,
                                Principal principal,
                                PolicyEnforcementPoint pep) {
        this.instanceIds = List.copyOf(Objects.requireNonNull(instanceIds, "instanceIds must not be null"));
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.stateMachine = Objects.requireNonNull(stateMachine, "stateMachine must not be null");
        this.pep = pep;
        this.context = CommandContext.of(
                Objects.requireNonNull(principal, "principal must not be null"),
                Map.of("instanceIds", instanceIds));
    }

    @Override
    public String actionName() { return "StopInstances"; }

    /**
     * Transitions each instance RUNNING → STOPPING → STOPPED.
     *
     * @return list of instance IDs that were successfully stopped
     * @throws IllegalStateException if any instance is not in RUNNING state
     * @throws IllegalArgumentException if any instance ID is not found
     */
    @Override
    public List<String> execute() {
        List<String> stopped = new ArrayList<>();
        for (String id : instanceIds) {
            InstanceAggregate instance = findInstance(id);
            ComputeAuthorizationHelper.enforceAction(pep, context.principal(),
                    "compute:StopInstances", instance.getAccountId(), "compute:instance", id);
            validateState(instance, InstanceState.RUNNING, "StopInstances");
            stateMachine.transition(instance, InstanceState.STOPPING, "StopInstances requested");
            stateMachine.transition(instance, InstanceState.STOPPED, "Stop complete");
            instanceRepository.save(instance);
            stopped.add(id);
        }
        return List.copyOf(stopped);
    }

    @Override
    public CommandContext getContext() { return context; }

    private InstanceAggregate findInstance(String id) {
        return instanceRepository.findById(InstanceId.of(id))
                .orElseThrow(() -> new IllegalArgumentException(
                        "Instance '" + id + "' not found."));
    }

    private void validateState(InstanceAggregate instance, InstanceState required, String operation) {
        if (instance.getState() != required) {
            throw new IllegalStateException(
                    "Cannot execute " + operation + " on instance '"
                    + instance.getInstanceId().getValue()
                    + "': current state is " + instance.getState()
                    + ", required state is " + required + ".");
        }
    }
}

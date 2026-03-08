package com.mycloud.compute.api;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.compute.storage.StorageService;
import com.mycloud.core.identity.Principal;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Command (GoF) that encapsulates the TerminateInstances operation.
 * Transitions each instance to SHUTTING_DOWN → TERMINATED and releases
 * storage resources according to the DeleteOnTermination policy.
 * Rejects instances already in TERMINATED state with a descriptive error.
 * Requirements: 11.6, 11.10
 */
public final class TerminateInstancesCommand implements ComputeCommand<List<String>> {

    private final List<String> instanceIds;
    private final InstanceRepository instanceRepository;
    private final InstanceStateMachine stateMachine;
    private final StorageService storageService;
    private final PolicyEnforcementPoint pep;
    private final CommandContext context;

    public TerminateInstancesCommand(List<String> instanceIds,
                                     InstanceRepository instanceRepository,
                                     InstanceStateMachine stateMachine,
                                     StorageService storageService,
                                     Principal principal) {
        this(instanceIds, instanceRepository, stateMachine, storageService, principal, null);
    }

    public TerminateInstancesCommand(List<String> instanceIds,
                                     InstanceRepository instanceRepository,
                                     InstanceStateMachine stateMachine,
                                     StorageService storageService,
                                     Principal principal,
                                     PolicyEnforcementPoint pep) {
        this.instanceIds = List.copyOf(Objects.requireNonNull(instanceIds, "instanceIds must not be null"));
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.stateMachine = Objects.requireNonNull(stateMachine, "stateMachine must not be null");
        this.storageService = Objects.requireNonNull(storageService, "storageService must not be null");
        this.pep = pep;
        this.context = CommandContext.of(
                Objects.requireNonNull(principal, "principal must not be null"),
                Map.of("instanceIds", instanceIds));
    }

    @Override
    public String actionName() { return "TerminateInstances"; }

    /**
     * Terminates each instance: transitions to SHUTTING_DOWN → TERMINATED,
     * then releases storage per DeleteOnTermination policy.
     *
     * @return list of instance IDs that were successfully terminated
     * @throws IllegalStateException if any instance is already TERMINATED or SHUTTING_DOWN
     * @throws IllegalArgumentException if any instance ID is not found
     */
    @Override
    public List<String> execute() {
        List<String> terminated = new ArrayList<>();
        for (String id : instanceIds) {
            InstanceAggregate instance = findInstance(id);
            ComputeAuthorizationHelper.enforceAction(pep, context.principal(),
                    "compute:TerminateInstances", instance.getAccountId(), "compute:instance", id);
            validateTerminable(instance);

            // If not already in SHUTTING_DOWN, transition through it
            if (instance.getState() != InstanceState.SHUTTING_DOWN) {
                stateMachine.transition(instance, InstanceState.SHUTTING_DOWN,
                        "TerminateInstances requested");
            }
            stateMachine.transition(instance, InstanceState.TERMINATED, "Cleanup complete");

            // Release storage per DeleteOnTermination policy
            storageService.handleTermination(
                    instance.getInstanceId().getValue(),
                    instance.getStorage().getBlockDeviceMappings());

            instanceRepository.save(instance);
            terminated.add(id);
        }
        return List.copyOf(terminated);
    }

    @Override
    public CommandContext getContext() { return context; }

    private InstanceAggregate findInstance(String id) {
        return instanceRepository.findById(InstanceId.of(id))
                .orElseThrow(() -> new IllegalArgumentException(
                        "Instance '" + id + "' not found."));
    }

    private void validateTerminable(InstanceAggregate instance) {
        InstanceState state = instance.getState();
        if (state == InstanceState.TERMINATED) {
            throw new IllegalStateException(
                    "Cannot execute TerminateInstances on instance '"
                    + instance.getInstanceId().getValue()
                    + "': instance is already TERMINATED.");
        }
        if (state == InstanceState.SHUTTING_DOWN) {
            throw new IllegalStateException(
                    "Cannot execute TerminateInstances on instance '"
                    + instance.getInstanceId().getValue()
                    + "': instance is already SHUTTING_DOWN.");
        }
    }
}

package com.mycloud.compute.api;

import com.mycloud.compute.admission.AdmissionResult;
import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.core.identity.Principal;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Command (GoF) that encapsulates the RunInstances operation.
 *
 * <p>Admits the {@link LaunchRequest} via {@link AdmissionService} and returns
 * the pre-allocated instance IDs immediately, without waiting for full
 * materialisation (async provisioning is handled by the Orchestrator).
 *
 * <p>Requirements: 11.3, 1.6
 */
public final class RunInstancesCommand implements ComputeCommand<List<String>> {

    private final LaunchRequest launchRequest;
    private final AdmissionService admissionService;
    private final CommandContext context;

    public RunInstancesCommand(LaunchRequest launchRequest,
                               AdmissionService admissionService,
                               Principal principal) {
        this.launchRequest = Objects.requireNonNull(launchRequest, "launchRequest must not be null");
        this.admissionService = Objects.requireNonNull(admissionService, "admissionService must not be null");
        this.context = CommandContext.of(
                Objects.requireNonNull(principal, "principal must not be null"),
                Map.of(
                        "requestId", launchRequest.requestId(),
                        "instanceTypeId", launchRequest.instanceTypeId(),
                        "imageId", launchRequest.imageId(),
                        "minCount", launchRequest.minCount(),
                        "maxCount", launchRequest.maxCount()
                ));
    }

    @Override
    public String actionName() {
        return "RunInstances";
    }

    /**
     * Admits the launch request and returns the allocated instance IDs.
     * Returns immediately — provisioning continues asynchronously.
     *
     * @return list of pre-allocated instance IDs
     * @throws RuntimeException wrapping any admission or authorization failure
     */
    @Override
    public List<String> execute() {
        try {
            AdmissionResult result = admissionService.admit(launchRequest, context.principal());
            return result.instanceIds();
        } catch (RuntimeException e) {
            throw e;
        } catch (Exception e) {
            throw new RuntimeException("RunInstances failed: " + e.getMessage(), e);
        }
    }

    @Override
    public CommandContext getContext() {
        return context;
    }
}

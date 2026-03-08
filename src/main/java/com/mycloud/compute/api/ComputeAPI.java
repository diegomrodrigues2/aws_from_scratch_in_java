package com.mycloud.compute.api;

import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.instance.InstanceSummary;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.orchestration.Orchestrator;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.compute.storage.StorageService;
import com.mycloud.core.identity.Principal;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Facade that dispatches compute API operations to the appropriate Command objects.
 * Integrates with IAM authorization and observability metrics.
 *
 * Requirements: 11.1, 11.2, 11.9, 14.5, 14.7
 */
public final class ComputeAPI {

    private final Orchestrator orchestrator;
    private final InstanceStateMachine stateMachine;
    private final InstanceRepository instanceRepository;
    private final StorageService storageService;
    private final AdmissionService admissionService;
    private final PolicyEnforcementPoint pep;
    private final ComputeMetrics metrics;

    public ComputeAPI(Orchestrator orchestrator,
                      InstanceStateMachine stateMachine,
                      InstanceRepository instanceRepository,
                      StorageService storageService,
                      AdmissionService admissionService,
                      PolicyEnforcementPoint pep,
                      MetricsCollector metricsCollector) {
        this.orchestrator = Objects.requireNonNull(orchestrator, "orchestrator must not be null");
        this.stateMachine = Objects.requireNonNull(stateMachine, "stateMachine must not be null");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.storageService = Objects.requireNonNull(storageService, "storageService must not be null");
        this.admissionService = Objects.requireNonNull(admissionService, "admissionService must not be null");
        this.pep = pep;
        this.metrics = metricsCollector != null ? new ComputeMetrics(metricsCollector) : null;
    }

    /**
     * Admits the launch request and starts async orchestration.
     * Returns instance IDs immediately without waiting for RUNNING state.
     */
    public List<String> runInstances(LaunchRequest request, Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("RunInstances");
            List<String> instanceIds = new RunInstancesCommand(request, admissionService, principal).execute();
            // Kick off orchestration asynchronously
            Thread orchestrationThread = new Thread(() -> {
                try {
                    orchestrator.orchestrate(request, principal);
                } catch (Exception ignored) {
                    // Errors are tracked in workflow events
                }
            }, "orchestrator-" + request.requestId());
            orchestrationThread.setDaemon(true);
            orchestrationThread.start();
            if (metrics != null) metrics.recordApiLatency("RunInstances", start);
            return instanceIds;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("RunInstances", 400);
            throw e;
        }
    }

    /** Stops running instances: RUNNING → STOPPING → STOPPED. */
    public List<String> stopInstances(List<String> instanceIds, Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("StopInstances");
            List<String> result = new StopInstancesCommand(
                    instanceIds, instanceRepository, stateMachine, principal, pep).execute();
            if (metrics != null) metrics.recordApiLatency("StopInstances", start);
            return result;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("StopInstances", 400);
            throw e;
        }
    }

    /** Starts stopped instances: STOPPED → PENDING. */
    public List<String> startInstances(List<String> instanceIds, Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("StartInstances");
            List<String> result = new StartInstancesCommand(
                    instanceIds, instanceRepository, stateMachine, principal, pep).execute();
            if (metrics != null) metrics.recordApiLatency("StartInstances", start);
            return result;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("StartInstances", 400);
            throw e;
        }
    }

    /** Reboots running instances: RUNNING → STOPPING → STOPPED → PENDING → RUNNING. */
    public List<String> rebootInstances(List<String> instanceIds, Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("RebootInstances");
            List<String> result = new RebootInstancesCommand(
                    instanceIds, instanceRepository, stateMachine, principal, pep).execute();
            if (metrics != null) metrics.recordApiLatency("RebootInstances", start);
            return result;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("RebootInstances", 400);
            throw e;
        }
    }

    /** Terminates instances and releases storage per DeleteOnTermination policy. */
    public List<String> terminateInstances(List<String> instanceIds, Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("TerminateInstances");
            List<String> result = new TerminateInstancesCommand(
                    instanceIds, instanceRepository, stateMachine, storageService, principal, pep).execute();
            if (metrics != null) metrics.recordApiLatency("TerminateInstances", start);
            return result;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("TerminateInstances", 400);
            throw e;
        }
    }

    /** Returns instance summaries filtered by the provided criteria. */
    public List<InstanceSummary> describeInstances(List<String> instanceIds,
                                                    Map<String, String> tagFilters,
                                                    Set<InstanceState> stateFilters,
                                                    String vpcId,
                                                    Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("DescribeInstances");
            List<InstanceSummary> result = new DescribeInstancesCommand(
                    instanceIds, tagFilters, stateFilters, vpcId, instanceRepository, principal).execute();
            if (metrics != null) metrics.recordApiLatency("DescribeInstances", start);
            return result;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("DescribeInstances", 400);
            throw e;
        }
    }

    /** Returns health status for the requested instances. */
    public List<InstanceStatus> describeInstanceStatus(List<String> instanceIds,
                                                        Map<String, ObservedInstanceState> observedStates,
                                                        Principal principal) {
        long start = System.currentTimeMillis();
        try {
            if (metrics != null) metrics.recordApiCall("DescribeInstanceStatus");
            List<InstanceStatus> result = new DescribeInstanceStatusCommand(
                    instanceIds, observedStates, instanceRepository, principal).execute();
            if (metrics != null) metrics.recordApiLatency("DescribeInstanceStatus", start);
            return result;
        } catch (RuntimeException e) {
            if (metrics != null) metrics.recordApiError("DescribeInstanceStatus", 400);
            throw e;
        }
    }
}

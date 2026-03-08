package com.mycloud.compute.orchestration;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.ServiceUnavailableException;
import com.mycloud.compute.admission.AdmissionResult;
import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.agent.DesiredInstanceSpec;
import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.instance.ComputeComponent;
import com.mycloud.compute.instance.ContextComponent;
import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.instance.InstanceAggregateBuilder;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.instance.InstanceType;
import com.mycloud.compute.instance.NetworkComponent;
import com.mycloud.compute.instance.StorageComponent;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.metadata.MetadataService;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.placement.InsufficientCapacityException;
import com.mycloud.compute.placement.PlacementConstraints;
import com.mycloud.compute.placement.PlacementLease;
import com.mycloud.compute.placement.PlacementService;
import com.mycloud.compute.repository.ImageRepository;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.compute.repository.InstanceTypeRepository;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.StorageService;
import com.mycloud.compute.storage.Volume;
import com.mycloud.core.identity.Principal;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.vpc.integration.NetworkProvider;
import com.mycloud.vpc.repository.SubnetRepository;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Orchestrates the full RunInstances workflow as a Finite State Machine.
 *
 * <p>Workflow states: Accepted → Admitted → Resolved → Scheduled → Allocated
 * → Provisioning → Booting → Running
 *
 * <p>On failure before Running: → RollbackPending → Failed
 *
 * <p>Retry logic: transient placement failures (expired lease) are retried up to
 * {@code maxRetries} times. Non-transient failures (InsufficientCapacityException)
 * trigger immediate rollback.
 *
 * Requirements: 13.1, 13.2, 13.3, 13.4, 13.5, 13.6, 13.7, 13.8, 13.9, 13.10, NF-5.3
 */
public final class Orchestrator {

    private static final int DEFAULT_MAX_RETRIES = 3;
    private static final long DEFAULT_CONVERGENCE_TIMEOUT_MS = 5_000L;
    private static final long CONVERGENCE_POLL_INTERVAL_MS = 100L;

    private final AdmissionService admissionService;
    private final PlacementService placementService;
    private final NetworkProvider networkProvider;
    private final StorageService storageService;
    private final MetadataService metadataService;
    private final InstanceStateMachine instanceStateMachine;
    private final InstanceRepository instanceRepository;
    private final ImageRepository imageRepository;
    private final SubnetRepository subnetRepository;
    private final InstanceTypeRepository instanceTypeRepository;
    private final LoadBalancer loadBalancer;

    /** Audit log of all workflow transitions. */
    private final CopyOnWriteArrayList<WorkflowEvent> workflowEvents = new CopyOnWriteArrayList<>();

    /** Registry of HostAgents keyed by hostId, for direct reconciliation calls. */
    private final ConcurrentHashMap<String, HostAgent> hostAgents = new ConcurrentHashMap<>();

    private final int maxRetries;
    private final long convergenceTimeoutMs;

    /** Optional metrics collector — null means no metrics are emitted. */
    private final MetricsCollector metricsCollector;

    // ── Constructors ──────────────────────────────────────────────────────────

    public Orchestrator(
            AdmissionService admissionService,
            PlacementService placementService,
            NetworkProvider networkProvider,
            StorageService storageService,
            MetadataService metadataService,
            InstanceStateMachine instanceStateMachine,
            InstanceRepository instanceRepository,
            ImageRepository imageRepository,
            SubnetRepository subnetRepository,
            InstanceTypeRepository instanceTypeRepository,
            LoadBalancer loadBalancer) {
        this(admissionService, placementService, networkProvider, storageService,
                metadataService, instanceStateMachine, instanceRepository,
                imageRepository, subnetRepository, instanceTypeRepository,
                loadBalancer, DEFAULT_MAX_RETRIES, DEFAULT_CONVERGENCE_TIMEOUT_MS);
    }

    public Orchestrator(
            AdmissionService admissionService,
            PlacementService placementService,
            NetworkProvider networkProvider,
            StorageService storageService,
            MetadataService metadataService,
            InstanceStateMachine instanceStateMachine,
            InstanceRepository instanceRepository,
            ImageRepository imageRepository,
            SubnetRepository subnetRepository,
            InstanceTypeRepository instanceTypeRepository,
            LoadBalancer loadBalancer,
            MetricsCollector metricsCollector) {
        this(admissionService, placementService, networkProvider, storageService,
                metadataService, instanceStateMachine, instanceRepository,
                imageRepository, subnetRepository, instanceTypeRepository,
                loadBalancer, DEFAULT_MAX_RETRIES, DEFAULT_CONVERGENCE_TIMEOUT_MS, metricsCollector);
    }

    public Orchestrator(
            AdmissionService admissionService,
            PlacementService placementService,
            NetworkProvider networkProvider,
            StorageService storageService,
            MetadataService metadataService,
            InstanceStateMachine instanceStateMachine,
            InstanceRepository instanceRepository,
            ImageRepository imageRepository,
            SubnetRepository subnetRepository,
            InstanceTypeRepository instanceTypeRepository,
            LoadBalancer loadBalancer,
            int maxRetries,
            long convergenceTimeoutMs) {
        this(admissionService, placementService, networkProvider, storageService,
                metadataService, instanceStateMachine, instanceRepository,
                imageRepository, subnetRepository, instanceTypeRepository,
                loadBalancer, maxRetries, convergenceTimeoutMs, null);
    }

    public Orchestrator(
            AdmissionService admissionService,
            PlacementService placementService,
            NetworkProvider networkProvider,
            StorageService storageService,
            MetadataService metadataService,
            InstanceStateMachine instanceStateMachine,
            InstanceRepository instanceRepository,
            ImageRepository imageRepository,
            SubnetRepository subnetRepository,
            InstanceTypeRepository instanceTypeRepository,
            LoadBalancer loadBalancer,
            int maxRetries,
            long convergenceTimeoutMs,
            MetricsCollector metricsCollector) {
        this.admissionService = Objects.requireNonNull(admissionService);
        this.placementService = Objects.requireNonNull(placementService);
        this.networkProvider = Objects.requireNonNull(networkProvider);
        this.storageService = Objects.requireNonNull(storageService);
        this.metadataService = Objects.requireNonNull(metadataService);
        this.instanceStateMachine = Objects.requireNonNull(instanceStateMachine);
        this.instanceRepository = Objects.requireNonNull(instanceRepository);
        this.imageRepository = Objects.requireNonNull(imageRepository);
        this.subnetRepository = Objects.requireNonNull(subnetRepository);
        this.instanceTypeRepository = Objects.requireNonNull(instanceTypeRepository);
        this.loadBalancer = Objects.requireNonNull(loadBalancer);
        this.maxRetries = maxRetries;
        this.convergenceTimeoutMs = convergenceTimeoutMs;
        this.metricsCollector = metricsCollector;
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Registers a HostAgent for direct reconciliation calls.
     */
    public void registerHostAgent(String hostId, HostAgent agent) {
        hostAgents.put(hostId, agent);
    }

    /**
     * Returns all workflow events for the given instance, ordered by timestamp.
     * Pass {@code null} to get global events (those not tied to a specific instance).
     */
    public List<WorkflowEvent> getWorkflowEvents(String instanceId) {
        return workflowEvents.stream()
                .filter(e -> instanceId == null
                        ? e.instanceId() == null
                        : instanceId.equals(e.instanceId()))
                .collect(Collectors.toUnmodifiableList());
    }

    /**
     * Executes the full RunInstances workflow synchronously.
     */
    public OrchestratorResult orchestrate(LaunchRequest launchRequest, Principal principal)
            throws OrchestratorException {

        Objects.requireNonNull(launchRequest, "launchRequest must not be null");
        Objects.requireNonNull(principal, "principal must not be null");

        if (metricsCollector != null) {
            metricsCollector.recordRequest("orchestrator");
        }
        long startMs = System.currentTimeMillis();

        recordTransition(null, null, WorkflowState.ACCEPTED, "RunInstances request received");

        try {
            OrchestratorResult result = runWorkflow(launchRequest, principal);
            if (metricsCollector != null) {
                metricsCollector.recordLatency("orchestrator", System.currentTimeMillis() - startMs);
                metricsCollector.recordSaturation("orchestrator",
                        (double) workflowEvents.size() / 10000);
            }
            return result;
        } catch (OrchestratorException e) {
            if (metricsCollector != null) {
                metricsCollector.recordError("orchestrator", 500);
            }
            throw e;
        } catch (Exception e) {
            if (metricsCollector != null) {
                metricsCollector.recordError("orchestrator", 500);
            }
            throw new OrchestratorException(
                    "Unexpected error in orchestration: " + e.getMessage(),
                    WorkflowState.ACCEPTED, e);
        }
    }

    // ── Workflow execution ────────────────────────────────────────────────────

    private OrchestratorResult runWorkflow(LaunchRequest launchRequest, Principal principal)
            throws OrchestratorException {

        AdmissionResult admissionResult = admit(launchRequest, principal);
        List<String> instanceIds = admissionResult.instanceIds();

        InstanceType instanceType = resolveInstanceType(launchRequest);
        Image image = resolveImage(launchRequest);
        String resolvedAZ = resolveAvailabilityZone(launchRequest);

        recordTransition(null, WorkflowState.ADMITTED, WorkflowState.RESOLVED,
                "Defaults resolved: AZ=" + resolvedAZ);

        Map<String, InstanceContext> contexts = new HashMap<>();

        try {
            scheduleInstances(instanceIds, instanceType, launchRequest, resolvedAZ, contexts);
            allocateResources(instanceIds, instanceType, image, launchRequest, resolvedAZ, contexts);
            provisionAndBoot(instanceIds, instanceType, image, launchRequest, resolvedAZ, contexts);

            recordTransition(null, WorkflowState.BOOTING, WorkflowState.RUNNING,
                    "All instances converged to RUNNING");

            return new OrchestratorResult(instanceIds, WorkflowState.RUNNING);

        } catch (Exception e) {
            performRollback(instanceIds, contexts, launchRequest, e);
            throw new OrchestratorException(
                    "Workflow failed: " + e.getMessage(), WorkflowState.ROLLBACK_PENDING, e);
        }
    }

    // ── ADMITTED ─────────────────────────────────────────────────────────────

    private AdmissionResult admit(LaunchRequest launchRequest, Principal principal)
            throws OrchestratorException {
        try {
            AdmissionResult result = admissionService.admit(launchRequest, principal);
            recordTransition(null, WorkflowState.ACCEPTED, WorkflowState.ADMITTED,
                    "Admission succeeded: " + result.instanceIds().size() + " instance(s)");
            return result;
        } catch (Exception e) {
            recordTransition(null, WorkflowState.ACCEPTED, WorkflowState.FAILED,
                    "Admission failed: " + e.getMessage());
            throw new OrchestratorException("Admission failed: " + e.getMessage(),
                    WorkflowState.ACCEPTED, e);
        }
    }

    // ── RESOLVED ─────────────────────────────────────────────────────────────

    private InstanceType resolveInstanceType(LaunchRequest request) throws OrchestratorException {
        return instanceTypeRepository.findById(request.instanceTypeId())
                .orElseThrow(() -> new OrchestratorException(
                        "InstanceType not found: " + request.instanceTypeId(),
                        WorkflowState.ADMITTED));
    }

    private Image resolveImage(LaunchRequest request) throws OrchestratorException {
        return imageRepository.findById(request.imageId())
                .orElseThrow(() -> new OrchestratorException(
                        "Image not found: " + request.imageId(),
                        WorkflowState.ADMITTED));
    }

    private String resolveAvailabilityZone(LaunchRequest request) throws OrchestratorException {
        if (request.availabilityZone() != null && !request.availabilityZone().isBlank()) {
            return request.availabilityZone();
        }
        return subnetRepository.findById(request.subnetId())
                .map(subnet -> subnet.availabilityZone())
                .orElseThrow(() -> new OrchestratorException(
                        "Subnet not found: " + request.subnetId(),
                        WorkflowState.ADMITTED));
    }

    // ── SCHEDULED ────────────────────────────────────────────────────────────

    private void scheduleInstances(
            List<String> instanceIds,
            InstanceType instanceType,
            LaunchRequest request,
            String resolvedAZ,
            Map<String, InstanceContext> contexts) throws Exception {

        for (String instanceId : instanceIds) {
            PlacementLease lease = scheduleWithRetry(instanceId, instanceType, request, resolvedAZ);
            contexts.put(instanceId, new InstanceContext(lease));
            recordTransition(instanceId, WorkflowState.RESOLVED, WorkflowState.SCHEDULED,
                    "Placed on host: " + lease.hostId());
        }
    }

    private PlacementLease scheduleWithRetry(
            String instanceId,
            InstanceType instanceType,
            LaunchRequest request,
            String resolvedAZ) throws Exception {

        PlacementConstraints constraints = new PlacementConstraints(
                resolvedAZ,
                request.placementGroupId(),
                instanceType.vCPUs(),
                instanceType.memoryMB(),
                instanceType.hardwareProfile(),
                null);

        Exception lastException = null;
        for (int attempt = 0; attempt <= maxRetries; attempt++) {
            try {
                PlacementLease lease = placementService.schedule(instanceId, constraints, null);
                if (lease.isExpired()) {
                    placementService.release(lease);
                    lastException = new RuntimeException("PlacementLease expired immediately for instance: " + instanceId);
                    continue;
                }
                return lease;
            } catch (InsufficientCapacityException e) {
                throw e;
            } catch (Exception e) {
                lastException = e;
            }
        }
        throw lastException != null ? lastException
                : new RuntimeException("Placement failed after " + maxRetries + " retries");
    }

    // ── ALLOCATED ────────────────────────────────────────────────────────────

    private void allocateResources(
            List<String> instanceIds,
            InstanceType instanceType,
            Image image,
            LaunchRequest request,
            String resolvedAZ,
            Map<String, InstanceContext> contexts) throws Exception {

        for (String instanceId : instanceIds) {
            InstanceContext ctx = contexts.get(instanceId);

            // Allocate primary ENI via VPC NetworkProvider
            ENI eni = networkProvider.createAttachment(
                    request.subnetId(), request.securityGroupIds(), true);
            // Attach to this workload/instance
            eni = networkProvider.attachToWorkload(eni.eniId(), instanceId);
            ctx.eni = eni;

            List<BlockDeviceMapping> bdms = effectiveBdms(request, image);
            List<Volume> volumes = storageService.resolveAndAttach(
                    instanceId, resolvedAZ, request.accountId(), bdms);
            ctx.volumes = volumes;
            ctx.blockDeviceMappings = bdms;

            MetadataProfile profile = new MetadataProfile(
                    instanceId,
                    instanceType.typeId(),
                    resolvedAZ,
                    request.region(),
                    eni.privateIpAddress(),
                    eni.publicIpAddress(),
                    eni.macAddress(),
                    eni.securityGroupIds(),
                    null,
                    request.userData(),
                    1L);
            ctx.metadataProfile = profile;

            InstanceAggregate aggregate = new InstanceAggregateBuilder()
                    .instanceId(InstanceId.of(instanceId))
                    .accountId(request.accountId())
                    .region(request.region())
                    .availabilityZone(resolvedAZ)
                    .compute(new ComputeComponent(instanceType, instanceType.vCPUs(), instanceType.memoryMB(), "mock"))
                    .network(new NetworkComponent(List.of(eni)))
                    .storage(new StorageComponent(bdms, volumes))
                    .context(new ContextComponent(profile, true))
                    .instanceType(instanceType)
                    .image(image)
                    .tags(request.tags() != null ? request.tags() : Map.of())
                    .build();

            instanceRepository.save(aggregate);
            ctx.aggregate = aggregate;

            recordTransition(instanceId, WorkflowState.SCHEDULED, WorkflowState.ALLOCATED,
                    "ENI and volumes allocated");
        }
    }

    private List<BlockDeviceMapping> effectiveBdms(LaunchRequest request, Image image) {
        if (request.blockDeviceMappings() != null && !request.blockDeviceMappings().isEmpty()) {
            return request.blockDeviceMappings();
        }
        return List.of(new BlockDeviceMapping("/dev/sda1", null, image.imageId(),
                image.sizeGB(), "gp2", true));
    }

    // ── PROVISIONING → BOOTING → RUNNING ─────────────────────────────────────

    private void provisionAndBoot(
            List<String> instanceIds,
            InstanceType instanceType,
            Image image,
            LaunchRequest request,
            String resolvedAZ,
            Map<String, InstanceContext> contexts) throws Exception {

        for (String instanceId : instanceIds) {
            InstanceContext ctx = contexts.get(instanceId);
            provisionInstance(instanceId, instanceType, image, request, resolvedAZ, ctx);
        }
    }

    private void provisionInstance(
            String instanceId,
            InstanceType instanceType,
            Image image,
            LaunchRequest request,
            String resolvedAZ,
            InstanceContext ctx) throws Exception {

        if (ctx.lease.isExpired()) {
            PlacementLease newLease = scheduleWithRetry(instanceId, instanceType, request, resolvedAZ);
            ctx.lease = newLease;
        }

        List<String> volumeIds = ctx.volumes.stream()
                .map(Volume::volumeId)
                .collect(Collectors.toList());
        List<String> eniIds = List.of(ctx.eni.eniId());

        DesiredInstanceSpec spec = new DesiredInstanceSpec(
                instanceId,
                1L,
                instanceType.vCPUs(),
                instanceType.memoryMB(),
                image.imageId(),
                volumeIds,
                eniIds,
                ctx.metadataProfile,
                InstanceState.RUNNING,
                Map.of());

        try {
            loadBalancer.route("host-agent", ctx.lease.hostId());
        } catch (ServiceUnavailableException e) {
            // HostAgent not in registry — fall through to direct registry lookup
        }

        HostAgent agent = hostAgents.get(ctx.lease.hostId());
        if (agent == null) {
            throw new OrchestratorException(
                    "No HostAgent registered for host: " + ctx.lease.hostId(),
                    WorkflowState.PROVISIONING);
        }

        recordTransition(instanceId, WorkflowState.ALLOCATED, WorkflowState.PROVISIONING,
                "DesiredInstanceSpec delivered to HostAgent on host: " + ctx.lease.hostId());

        agent.reconcile(spec, null);

        recordTransition(instanceId, WorkflowState.PROVISIONING, WorkflowState.BOOTING,
                "VM creation initiated");

        waitForConvergence(instanceId, agent, ctx);
    }

    private void waitForConvergence(String instanceId, HostAgent agent, InstanceContext ctx)
            throws OrchestratorException {

        long deadline = System.currentTimeMillis() + convergenceTimeoutMs;

        while (System.currentTimeMillis() < deadline) {
            ObservedInstanceState observed = agent.getObservedState(instanceId);
            if (observed != null && observed.currentPhase() == InstanceState.RUNNING) {
                instanceStateMachine.transition(ctx.aggregate, InstanceState.RUNNING,
                        "HostAgent confirmed convergence");
                return;
            }
            try {
                Thread.sleep(CONVERGENCE_POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new OrchestratorException(
                        "Interrupted while waiting for convergence of instance: " + instanceId,
                        WorkflowState.BOOTING, e);
            }
        }

        throw new OrchestratorException(
                "Convergence timeout for instance: " + instanceId
                        + " after " + convergenceTimeoutMs + "ms",
                WorkflowState.BOOTING);
    }

    // ── ROLLBACK ─────────────────────────────────────────────────────────────

    private void performRollback(
            List<String> instanceIds,
            Map<String, InstanceContext> contexts,
            LaunchRequest request,
            Exception cause) {

        recordTransition(null, null, WorkflowState.ROLLBACK_PENDING,
                "Rolling back due to: " + cause.getMessage());

        for (String instanceId : instanceIds) {
            InstanceContext ctx = contexts.get(instanceId);
            if (ctx == null) continue;
            releaseInstanceResources(instanceId, ctx, request);
        }

        recordTransition(null, WorkflowState.ROLLBACK_PENDING, WorkflowState.FAILED,
                "Rollback complete");
    }

    private void releaseInstanceResources(
            String instanceId,
            InstanceContext ctx,
            LaunchRequest request) {

        if (ctx.lease != null) {
            try {
                placementService.release(ctx.lease);
            } catch (Exception ignored) {}
        }

        try {
            networkProvider.releaseWorkloadAttachments(instanceId);
        } catch (Exception ignored) {}

        if (ctx.blockDeviceMappings != null) {
            try {
                storageService.handleTermination(instanceId, ctx.blockDeviceMappings);
            } catch (Exception ignored) {}
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private WorkflowEvent recordTransition(
            String instanceId,
            WorkflowState from,
            WorkflowState to,
            String reason) {
        WorkflowEvent event = new WorkflowEvent(
                UUID.randomUUID().toString(),
                instanceId,
                from,
                to,
                System.currentTimeMillis(),
                reason);
        workflowEvents.add(event);
        return event;
    }

    // ── Inner class: per-instance mutable context ─────────────────────────────

    private static final class InstanceContext {
        PlacementLease lease;
        ENI eni;
        List<Volume> volumes;
        List<BlockDeviceMapping> blockDeviceMappings;
        MetadataProfile metadataProfile;
        InstanceAggregate aggregate;

        InstanceContext(PlacementLease lease) {
            this.lease = lease;
        }
    }
}

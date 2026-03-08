package com.mycloud.compute.agent;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.vmm.VMMException;
import com.mycloud.compute.vmm.VMMProvider;
import com.mycloud.compute.vmm.VMMProviderFactory;
import com.mycloud.compute.vmm.VMStatus;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.VirtualPacket;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.logging.Logger;

/**
 * Concrete implementation of ReconciliationLoop for the DataPlane host agent.
 *
 * Responsibilities:
 * - Reconciles DesiredInstanceSpec with real VM state via RuntimeAdapter
 * - Publishes ObservedInstanceState after each reconciliation
 * - Sends periodic heartbeats to the ControlPlane via HeartbeatPublisher
 * - Registers itself in the ServiceRegistry with capacity metadata
 * - Operates autonomously during network partitions (Running VMs keep running)
 * - Registers egress interception callbacks when instances transition to RUNNING
 * - Handles VXLAN packet reception for cross-host delivery
 *
 * Requirements: 7.2, 7.3, 7.5, 7.6, 7.7, 7.8, 4.1, 4.2, 4.3, 4.4, 6.2, 6.3, 8.2
 */
public class HostAgent extends ReconciliationLoop {

    private static final Logger LOGGER = Logger.getLogger(HostAgent.class.getName());

    static final String SERVICE_ID = "host-agent";

    private final String hostId;
    private final RuntimeAdapter runtimeAdapter;
    private final VMMProvider vmmProvider;
    private final ServiceRegistry serviceRegistry;
    private final HeartbeatPublisher heartbeatPublisher;

    /** Tracks instance IDs for which an egress callback has been registered. */
    private final Set<String> registeredEgressCallbacks = ConcurrentHashMap.newKeySet();

    /** Stores the last ObservedInstanceState per instanceId. */
    private final ConcurrentHashMap<String, ObservedInstanceState> observedStates = new ConcurrentHashMap<>();

    /** Optional callback invoked after each reconciliation with the new ObservedInstanceState. */
    private Consumer<ObservedInstanceState> stateReporter;

    /** Optional FlowLogger for VXLAN discard events. */
    private final FlowLogger flowLogger;

    /** Optional repository for resolving VNI → VirtualNetwork. */
    private final VirtualNetworkRepository virtualNetworkRepository;

    /** Optional repository for resolving destination IP → instance. */
    private final AttachmentRepository attachmentRepository;

    // ── Constructors ──────────────────────────────────────────────────────────

    /** Original constructor — creates RuntimeAdapter internally (backward-compatible). */
    public HostAgent(String hostId,
                     VMMProviderFactory vmmProviderFactory,
                     ServiceRegistry serviceRegistry) {
        this(hostId, vmmProviderFactory, serviceRegistry, HeartbeatPublisher.DEFAULT_INTERVAL_SECONDS);
    }

    /** Original constructor with heartbeat interval — creates RuntimeAdapter internally (backward-compatible). */
    public HostAgent(String hostId,
                     VMMProviderFactory vmmProviderFactory,
                     ServiceRegistry serviceRegistry,
                     long heartbeatIntervalSeconds) {
        VMMProvider provider = vmmProviderFactory.createProvider();
        this.hostId = hostId;
        this.vmmProvider = provider;
        this.runtimeAdapter = new RuntimeAdapter(provider);
        this.serviceRegistry = serviceRegistry;
        this.heartbeatPublisher = new HeartbeatPublisher(
            serviceRegistry, SERVICE_ID, hostId, heartbeatIntervalSeconds);
        this.flowLogger = null;
        this.virtualNetworkRepository = null;
        this.attachmentRepository = null;
    }

    /**
     * Full constructor for data-plane use case — accepts injected dependencies.
     * Enables egress interception, VXLAN reception, and flow logging.
     *
     * Requirements: 4.1, 4.2, 4.3, 4.4, 6.2, 6.3, 8.2
     */
    public HostAgent(String hostId,
                     VMMProvider vmmProvider,
                     RuntimeAdapter runtimeAdapter,
                     ServiceRegistry serviceRegistry,
                     FlowLogger flowLogger,
                     VirtualNetworkRepository virtualNetworkRepository,
                     AttachmentRepository attachmentRepository) {
        this.hostId = hostId;
        this.vmmProvider = vmmProvider;
        this.runtimeAdapter = runtimeAdapter;
        this.serviceRegistry = serviceRegistry;
        this.heartbeatPublisher = new HeartbeatPublisher(
            serviceRegistry, SERVICE_ID, hostId, HeartbeatPublisher.DEFAULT_INTERVAL_SECONDS);
        this.flowLogger = flowLogger;
        this.virtualNetworkRepository = virtualNetworkRepository;
        this.attachmentRepository = attachmentRepository;
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────

    /**
     * Registers this agent in the ServiceRegistry and starts heartbeat publishing.
     *
     * @param host     the host address
     * @param port     the agent port
     * @param metadata capacity metadata (az, vcpus_total, memory_total_mb, etc.)
     */
    public void start(String host, int port, Map<String, String> metadata) {
        ServiceInstance registration = new ServiceInstance(
            SERVICE_ID,
            hostId,
            host,
            port,
            "1.0.0",
            "/health",
            metadata,
            HealthStatus.HEALTHY
        );
        serviceRegistry.register(registration);
        heartbeatPublisher.start();
    }

    /** Stops heartbeat publishing and deregisters from the ServiceRegistry. */
    public void stop() {
        heartbeatPublisher.stop();
        serviceRegistry.deregister(SERVICE_ID, hostId);
    }

    // ── ReconciliationLoop steps ──────────────────────────────────────────────

    @Override
    protected void prepare(DesiredInstanceSpec desired) {
        // In a real implementation: pre-pull image, pre-allocate local disk, etc.
        // For the mock provider, no preparation is needed.
    }

    @Override
    protected void execute(DesiredInstanceSpec desired, ObservedInstanceState current) {
        try {
            runtimeAdapter.converge(desired);
        } catch (VMMException e) {
            ObservedInstanceState errorState = new ObservedInstanceState(
                desired.instanceId(),
                current != null ? current.currentPhase() : InstanceState.PENDING,
                "DEGRADED",
                current != null ? current.appliedVersion() : 0L,
                Map.of(),
                e.getMessage(),
                e.isTransient(),
                System.currentTimeMillis()
            );
            observedStates.put(desired.instanceId(), errorState);
            throw e; // re-throw so monitor/report are skipped on fatal errors
        }
    }

    @Override
    protected void monitor(DesiredInstanceSpec desired) {
        String instanceId = desired.instanceId();
        VMStatus vmStatus = runtimeAdapter.getVMStatus(instanceId);
        InstanceState phase = runtimeAdapter.toInstanceState(vmStatus);
        String health = (vmStatus == VMStatus.RUNNING) ? "HEALTHY" : "OK";

        // Register egress callback when instance transitions to RUNNING
        if (vmStatus == VMStatus.RUNNING && !registeredEgressCallbacks.contains(instanceId)) {
            try {
                vmmProvider.interceptEgress(instanceId, pkt -> onEgressPacket(instanceId, pkt));
                registeredEgressCallbacks.add(instanceId);
            } catch (Exception e) {
                LOGGER.warning("Failed to register egress callback for instance " + instanceId + ": " + e.getMessage());
            }
        }

        // Remove egress callback when instance is terminated or stopped
        if ((vmStatus == VMStatus.TERMINATED || vmStatus == VMStatus.STOPPED)
                && registeredEgressCallbacks.contains(instanceId)) {
            removeEgressCallback(instanceId);
        }

        ObservedInstanceState observed = new ObservedInstanceState(
            instanceId,
            phase,
            health,
            desired.version(),
            Map.of("vmStatus", vmStatus.name()),
            null,
            false,
            System.currentTimeMillis()
        );
        observedStates.put(instanceId, observed);
    }

    @Override
    protected void report(DesiredInstanceSpec desired) {
        ObservedInstanceState observed = observedStates.get(desired.instanceId());
        if (observed != null && stateReporter != null) {
            stateReporter.accept(observed);
        }
    }

    // ── Network interception ──────────────────────────────────────────────────

    /**
     * Egress callback: delegates to RuntimeAdapter.forwardPacket().
     * Captures any exception to protect the stability of the source VM.
     *
     * Requirements: 4.3, 4.4, 8.2
     */
    public void onEgressPacket(String instanceId, VirtualPacket packet) {
        try {
            runtimeAdapter.forwardPacket(instanceId, packet);
        } catch (Exception e) {
            LOGGER.severe("Error processing egress packet from instance " + instanceId
                    + ": " + e.getMessage() + " — packet discarded");
        }
    }

    /**
     * Receives a VXLAN-encapsulated packet from a remote host.
     * Validates the VNI, finds the destination instance, and delivers via VMMProvider.
     * If the VNI is unknown, discards the packet and logs via FlowLogger.
     *
     * Requirements: 6.2, 6.3
     */
    public void receiveVxlan(int vni, VirtualPacket packet) {
        if (virtualNetworkRepository == null || attachmentRepository == null) {
            LOGGER.warning("receiveVxlan called but repositories not configured — packet discarded");
            return;
        }

        // Find the VirtualNetwork for this VNI
        Optional<VirtualNetwork> vnOpt = virtualNetworkRepository.findByVni(vni);

        if (vnOpt.isEmpty()) {
            // VNI unknown — discard and log
            if (flowLogger != null) {
                flowLogger.log(new FlowLogRecord(
                        null,
                        packet.sourceIp(),
                        packet.destinationIp(),
                        packet.protocol(),
                        packet.sourcePort(),
                        packet.destinationPort(),
                        FlowAction.REJECT,
                        1L,
                        0L,
                        System.currentTimeMillis()));
            }
            LOGGER.warning("receiveVxlan: unknown VNI " + vni + " — packet discarded");
            return;
        }

        VirtualNetwork vn = vnOpt.get();

        // Find the destination attachment by matching IP in this VN
        List<com.mycloud.vpc.intent.Attachment> attachments =
                attachmentRepository.findByVirtualNetworkId(vn.virtualNetworkId());

        Optional<com.mycloud.vpc.intent.Attachment> destAttachment = attachments.stream()
                .filter(a -> packet.destinationIp().equals(a.privateIpAddress()))
                .findFirst();

        if (destAttachment.isEmpty() || destAttachment.get().workloadId() == null) {
            LOGGER.warning("receiveVxlan: no destination instance found for IP "
                    + packet.destinationIp() + " in VNI " + vni + " — packet discarded");
            return;
        }

        try {
            vmmProvider.deliverPacket(destAttachment.get().workloadId(), packet);
        } catch (Exception e) {
            LOGGER.warning("receiveVxlan: failed to deliver packet to instance "
                    + destAttachment.get().workloadId() + ": " + e.getMessage());
        }
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Sets a callback to receive ObservedInstanceState after each reconciliation.
     * Used by the ControlPlane to receive state updates.
     */
    public void setStateReporter(Consumer<ObservedInstanceState> reporter) {
        this.stateReporter = reporter;
    }

    /** Returns the last observed state for the given instance, or null if unknown. */
    public ObservedInstanceState getObservedState(String instanceId) {
        return observedStates.get(instanceId);
    }

    /** Returns all currently observed states (for reconnection reconciliation). */
    public Map<String, ObservedInstanceState> getAllObservedStates() {
        return Map.copyOf(observedStates);
    }

    public String getHostId() {
        return hostId;
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void removeEgressCallback(String instanceId) {
        try {
            vmmProvider.interceptEgress(instanceId, null);
        } catch (Exception e) {
            // VM may already be gone; log and continue
            LOGGER.fine("Could not remove egress callback for instance " + instanceId + ": " + e.getMessage());
        } finally {
            registeredEgressCallbacks.remove(instanceId);
        }
    }
}

package com.mycloud.compute.agent;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.vmm.VMMException;
import com.mycloud.compute.vmm.VMMProvider;
import com.mycloud.compute.vmm.VMStatus;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.vpc.control.MappingEntry;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowLogRecord;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.data.VirtualPacket;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;

import java.util.List;
import java.util.Optional;

/**
 * Translates ControlPlane lifecycle operations into VMMProvider calls.
 * Reports errors with transient/terminal distinction for retry decisions.
 * Also handles east-west packet forwarding through the PacketPipeline.
 *
 * Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 4.3, 7.2, 7.4, 8.2, 8.4
 */
public class RuntimeAdapter {

    private static final String METRIC_PROCESSED = "vpc.enforcement.eastwest.processed";
    private static final String METRIC_REJECTED  = "vpc.enforcement.eastwest.rejected";

    private final VMMProvider vmmProvider;
    private final PacketPipeline packetPipeline;
    private final AttachmentRepository attachmentRepository;
    private final MappingService mappingService;
    private final VirtualNetworkRepository virtualNetworkRepository;
    private final FlowLogger flowLogger;
    private final MetricsCollector metricsCollector;
    private final VxlanTransport vxlanTransport;
    private final String hostId;

    /** Backward-compatible constructor for HostAgent (no data-plane dependencies). */
    public RuntimeAdapter(VMMProvider vmmProvider) {
        this(vmmProvider, null, null, null, null, null, null, null, null);
    }

    /** Full constructor with all data-plane dependencies. */
    public RuntimeAdapter(
            VMMProvider vmmProvider,
            PacketPipeline packetPipeline,
            AttachmentRepository attachmentRepository,
            MappingService mappingService,
            VirtualNetworkRepository virtualNetworkRepository,
            FlowLogger flowLogger,
            MetricsCollector metricsCollector,
            VxlanTransport vxlanTransport,
            String hostId) {
        this.vmmProvider = vmmProvider;
        this.packetPipeline = packetPipeline;
        this.attachmentRepository = attachmentRepository;
        this.mappingService = mappingService;
        this.virtualNetworkRepository = virtualNetworkRepository;
        this.flowLogger = flowLogger;
        this.metricsCollector = metricsCollector;
        this.vxlanTransport = vxlanTransport;
        this.hostId = hostId;
    }

    /**
     * Converges the VM toward the desired state.
     * Creates the VM if it doesn't exist yet, then applies the target lifecycle operation.
     *
     * @throws VMMException if the VMM operation fails (check isTransient() for retry)
     */
    public void converge(DesiredInstanceSpec spec) {
        VMStatus current = vmmProvider.getVMStatus(spec.instanceId());

        switch (spec.desiredState()) {
            case RUNNING -> {
                if (current == VMStatus.TERMINATED || current == null) {
                    vmmProvider.createVM(spec.instanceId(), spec.vCPUs(), spec.memoryMB(), spec.imageRef());
                }
                if (current != VMStatus.RUNNING) {
                    vmmProvider.startVM(spec.instanceId());
                }
            }
            case STOPPED -> {
                if (current == VMStatus.RUNNING) {
                    vmmProvider.stopVM(spec.instanceId());
                }
            }
            case TERMINATED -> {
                if (current != VMStatus.TERMINATED) {
                    vmmProvider.terminateVM(spec.instanceId());
                }
            }
            default -> { /* PENDING, STOPPING, SHUTTING_DOWN — no direct VMM action */ }
        }
    }

    /** Maps VMStatus to InstanceState for ObservedInstanceState reporting. */
    public InstanceState toInstanceState(VMStatus vmStatus) {
        return switch (vmStatus) {
            case CREATING -> InstanceState.PENDING;
            case RUNNING, REBOOTING -> InstanceState.RUNNING;
            case STOPPING -> InstanceState.STOPPING;
            case STOPPED -> InstanceState.STOPPED;
            case TERMINATING -> InstanceState.SHUTTING_DOWN;
            case TERMINATED -> InstanceState.TERMINATED;
            case ERROR -> InstanceState.SHUTTING_DOWN;
        };
    }

    /** Returns the current VMStatus for the given instance. */
    public VMStatus getVMStatus(String instanceId) {
        return vmmProvider.getVMStatus(instanceId);
    }

    /**
     * Processes an egress packet: builds PacketContext, invokes PacketPipeline,
     * and forwards accepted packets to the correct destination.
     *
     * Requirements: 3.1, 3.2, 3.3, 3.4, 3.5, 3.6, 3.7, 7.2, 7.4, 8.2, 8.4
     */
    public void forwardPacket(String sourceInstanceId, VirtualPacket packet) {
        try {
            // 1. Record processed metric
            if (metricsCollector != null) {
                metricsCollector.recordRequest(METRIC_PROCESSED);
            }

            // 2. Fetch Attachment for the source instance
            List<Attachment> attachments = attachmentRepository.findByWorkloadId(sourceInstanceId);
            if (attachments.isEmpty()) {
                logDiscard(packet, sourceInstanceId, "no attachment found for instance");
                return;
            }
            Attachment attachment = attachments.get(0);

            // 3. Build PacketContext
            PacketContext ctx = new PacketContext(
                    packet.sourceIp(),
                    packet.destinationIp(),
                    packet.protocol(),
                    packet.sourcePort(),
                    packet.destinationPort());
            ctx.setSourceAttachmentId(attachment.attachmentId());

            // 4. Invoke PacketPipeline
            FlowAction action = packetPipeline.processPacket(ctx);

            // 5. Handle REJECT
            if (action == FlowAction.REJECT) {
                logDiscard(packet, sourceInstanceId, "pipeline rejected packet");
                if (metricsCollector != null) {
                    metricsCollector.recordRequest(METRIC_REJECTED);
                }
                return;
            }

            // 6. ACCEPT — resolve destination via MappingService using VNI from VirtualNetwork
            Optional<VirtualNetwork> vnOpt = virtualNetworkRepository.findById(attachment.virtualNetworkId());
            if (vnOpt.isEmpty()) {
                logDiscard(packet, sourceInstanceId, "virtual network not found: " + attachment.virtualNetworkId());
                return;
            }
            int vni = vnOpt.get().vni();

            Optional<MappingEntry> mappingOpt = mappingService.resolve(vni, packet.destinationIp());
            if (mappingOpt.isEmpty()) {
                // 9. No mapping found — discard and log
                logDiscard(packet, sourceInstanceId, "no mapping for destination " + packet.destinationIp());
                return;
            }

            MappingEntry mapping = mappingOpt.get();

            // 7. Same host — deliver locally via the destination instance's workloadId
            if (mapping.hostId().equals(this.hostId)) {
                // Find the attachment with the destination IP to get the workloadId (instanceId)
                List<Attachment> destAttachments = attachmentRepository.findByVirtualNetworkId(attachment.virtualNetworkId());
                Optional<Attachment> destAttachment = destAttachments.stream()
                        .filter(a -> packet.destinationIp().equals(a.privateIpAddress()))
                        .findFirst();
                if (destAttachment.isPresent() && destAttachment.get().workloadId() != null) {
                    vmmProvider.deliverPacket(destAttachment.get().workloadId(), packet);
                } else {
                    logDiscard(packet, sourceInstanceId, "destination instance not found for IP " + packet.destinationIp());
                }
            } else {
                // 8. Different host — forward via VXLAN overlay
                vxlanTransport.send(mapping.hostId(), vni, packet);
            }

        } catch (Exception e) {
            // 10. Catch any exception — discard packet, log error, do not propagate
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
        }
    }

    private void logDiscard(VirtualPacket packet, String sourceInstanceId, String reason) {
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
    }
}

package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.NetworkContext;
import com.mycloud.vpc.intent.NextHopIntent;

/**
 * Mutable context for a packet traversing the {@link PacketPipeline}.
 * Handlers read and write fields as the packet progresses through the chain.
 *
 * <p>Requirements: 9.1, 9.2
 */
public class PacketContext {

    // Immutable packet header fields
    private final String sourceIp;
    private final String destinationIp;
    private final String protocol;
    private final int sourcePort;
    private final int destinationPort;

    // Set by ClassificationHandler
    private NetworkContext networkContext;
    private String sourceAttachmentId;

    // Set by RoutingHandler
    private String destinationAttachmentId;
    private NextHopIntent resolvedNextHop;

    // Set when packet is accepted or rejected
    private FlowAction action = FlowAction.ACCEPT;
    private String rejectionReason;

    public PacketContext(String sourceIp, String destinationIp, String protocol,
                         int sourcePort, int destinationPort) {
        this.sourceIp = sourceIp;
        this.destinationIp = destinationIp;
        this.protocol = protocol;
        this.sourcePort = sourcePort;
        this.destinationPort = destinationPort;
    }

    public String getSourceIp() {
        return sourceIp;
    }

    public String getDestinationIp() {
        return destinationIp;
    }

    public String getProtocol() {
        return protocol;
    }

    public int getSourcePort() {
        return sourcePort;
    }

    public int getDestinationPort() {
        return destinationPort;
    }

    public NetworkContext getNetworkContext() {
        return networkContext;
    }

    public void setNetworkContext(NetworkContext networkContext) {
        this.networkContext = networkContext;
    }

    public String getSourceAttachmentId() {
        return sourceAttachmentId;
    }

    public void setSourceAttachmentId(String sourceAttachmentId) {
        this.sourceAttachmentId = sourceAttachmentId;
    }

    public String getDestinationAttachmentId() {
        return destinationAttachmentId;
    }

    public void setDestinationAttachmentId(String destinationAttachmentId) {
        this.destinationAttachmentId = destinationAttachmentId;
    }

    public NextHopIntent getResolvedNextHop() {
        return resolvedNextHop;
    }

    public void setResolvedNextHop(NextHopIntent resolvedNextHop) {
        this.resolvedNextHop = resolvedNextHop;
    }

    public FlowAction getAction() {
        return action;
    }

    public void setAction(FlowAction action) {
        this.action = action;
    }

    public String getRejectionReason() {
        return rejectionReason;
    }

    public void setRejectionReason(String rejectionReason) {
        this.rejectionReason = rejectionReason;
    }
}

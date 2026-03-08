package com.mycloud.vpc.data;

import com.mycloud.vpc.intent.NetworkContext;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Connection tracking table for stateful SecurityGroup enforcement.
 * Indexed by 5-tuple + NetworkContext (key: "vni:srcIp:dstIp:proto:srcPort:dstPort").
 *
 * <p>Requirements: 5.2, 5.4
 */
public class ConntrackTable {

    private final ConcurrentHashMap<String, ConntrackEntry> entries = new ConcurrentHashMap<>();

    /** Registers a new flow as established. */
    public void track(ConntrackEntry entry) {
        entries.put(
            forwardKey(entry.networkContext(), entry.sourceIp(), entry.destinationIp(),
                entry.protocol(), entry.sourcePort(), entry.destinationPort()),
            entry
        );
    }

    /**
     * Checks if there is an established flow for the REVERSE direction of the given packet.
     * The reverse flow has src/dst IPs and ports swapped.
     */
    public boolean hasReverseFlow(PacketContext ctx) {
        if (ctx.getNetworkContext() == null) return false;
        String key = forwardKey(
            ctx.getNetworkContext(),
            ctx.getDestinationIp(), ctx.getSourceIp(),
            ctx.getProtocol(), ctx.getDestinationPort(), ctx.getSourcePort()
        );
        return entries.containsKey(key);
    }

    /** Removes entries whose {@code lastSeenAt} is older than {@code maxAgeMs}. */
    public void expireEntries(long maxAgeMs) {
        long cutoff = System.currentTimeMillis() - maxAgeMs;
        entries.entrySet().removeIf(e -> e.getValue().lastSeenAt() < cutoff);
    }

    private static String forwardKey(NetworkContext ctx, String srcIp, String dstIp,
                                      String proto, int srcPort, int dstPort) {
        return ctx.vni() + ":" + srcIp + ":" + dstIp + ":" + proto + ":" + srcPort + ":" + dstPort;
    }
}

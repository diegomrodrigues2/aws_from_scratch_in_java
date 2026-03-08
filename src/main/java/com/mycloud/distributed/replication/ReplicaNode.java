package com.mycloud.distributed.replication;

import java.util.function.Function;

/**
 * Represents a single replica node in a replication group.
 *
 * <p>The {@code writeHandler} is a simulation hook — in production this would be a network call.
 * Tests can inject custom behavior (e.g. failures, delays) via the handler.
 * The default handler always returns {@code true} (successful write).
 */
public final class ReplicaNode {

    private final String nodeId;
    private final String host;
    private final int port;
    private final boolean isPrimary;
    private final Function<byte[], Boolean> writeHandler;

    /** Creates a node with the default write handler (always succeeds). */
    public ReplicaNode(String nodeId, String host, int port, boolean isPrimary) {
        this(nodeId, host, port, isPrimary, data -> true);
    }

    /** Creates a node with a custom write handler for simulation/testing. */
    public ReplicaNode(String nodeId, String host, int port, boolean isPrimary,
                       Function<byte[], Boolean> writeHandler) {
        if (nodeId == null || nodeId.isBlank()) {
            throw new IllegalArgumentException("nodeId must not be blank");
        }
        if (host == null || host.isBlank()) {
            throw new IllegalArgumentException("host must not be blank");
        }
        if (port <= 0 || port > 65535) {
            throw new IllegalArgumentException("port must be in range 1-65535");
        }
        if (writeHandler == null) {
            throw new IllegalArgumentException("writeHandler must not be null");
        }
        this.nodeId = nodeId;
        this.host = host;
        this.port = port;
        this.isPrimary = isPrimary;
        this.writeHandler = writeHandler;
    }

    /**
     * Simulates writing data to this node.
     *
     * @param data the bytes to write
     * @return {@code true} if the write succeeded, {@code false} otherwise
     */
    public boolean write(byte[] data) {
        return writeHandler.apply(data);
    }

    public String getNodeId() { return nodeId; }
    public String getHost()   { return host; }
    public int getPort()      { return port; }
    public boolean isPrimary() { return isPrimary; }

    /** Returns a copy of this node with {@code isPrimary} set to the given value. */
    public ReplicaNode withPrimary(boolean primary) {
        return new ReplicaNode(nodeId, host, port, primary, writeHandler);
    }

    @Override
    public String toString() {
        return "ReplicaNode{nodeId='" + nodeId + "', host='" + host + "', port=" + port
                + ", isPrimary=" + isPrimary + '}';
    }
}

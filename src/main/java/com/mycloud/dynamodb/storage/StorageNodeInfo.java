package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.NodeHealth;

import java.util.Objects;

/**
 * Immutable value object representing a launched storage node.
 *
 * <p>Holds the identity, location and current health of a storage node
 * managed by {@link StorageNodeManager}.
 *
 * <p>Satisfies Requirements 6.1, 6.7, 6.8.
 */
public final class StorageNodeInfo {

    private final String nodeId;
    private final String availabilityZone;
    private final String host;
    private final int port;
    private final NodeHealth status;

    public StorageNodeInfo(String nodeId, String availabilityZone,
                           String host, int port, NodeHealth status) {
        this.nodeId = Objects.requireNonNull(nodeId, "nodeId must not be null");
        this.availabilityZone = Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        this.host = Objects.requireNonNull(host, "host must not be null");
        this.port = port;
        this.status = Objects.requireNonNull(status, "status must not be null");
    }

    public String getNodeId() { return nodeId; }
    public String getAvailabilityZone() { return availabilityZone; }
    public String getHost() { return host; }
    public int getPort() { return port; }
    public NodeHealth getStatus() { return status; }

    /** Returns a copy with an updated health status. */
    public StorageNodeInfo withStatus(NodeHealth newStatus) {
        return new StorageNodeInfo(nodeId, availabilityZone, host, port, newStatus);
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof StorageNodeInfo)) return false;
        StorageNodeInfo that = (StorageNodeInfo) o;
        return port == that.port
                && Objects.equals(nodeId, that.nodeId)
                && Objects.equals(availabilityZone, that.availabilityZone)
                && Objects.equals(host, that.host)
                && status == that.status;
    }

    @Override
    public int hashCode() {
        return Objects.hash(nodeId, availabilityZone, host, port, status);
    }

    @Override
    public String toString() {
        return "StorageNodeInfo{nodeId='" + nodeId + "', az='" + availabilityZone
                + "', host='" + host + "', port=" + port + ", status=" + status + '}';
    }
}

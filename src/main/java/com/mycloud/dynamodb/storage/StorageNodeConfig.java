package com.mycloud.dynamodb.storage;

/**
 * Immutable configuration value object for a storage node.
 *
 * <p>Use {@link Builder} to construct instances.
 */
public final class StorageNodeConfig {

    private final String nodeId;
    private final String host;
    private final int port;
    private final String availabilityZone;
    /** Optional AES-256 encryption key (hex). Null or empty means no encryption. */
    private final String encryptionKey;
    /** Data directory inside the container. Defaults to /data when null. */
    private final String dataDir;

    private StorageNodeConfig(Builder builder) {
        this.nodeId = builder.nodeId;
        this.host = builder.host;
        this.port = builder.port;
        this.availabilityZone = builder.availabilityZone;
        this.encryptionKey = builder.encryptionKey;
        this.dataDir = builder.dataDir;
    }

    public String getNodeId() { return nodeId; }
    public String getHost() { return host; }
    public int getPort() { return port; }
    public String getAvailabilityZone() { return availabilityZone; }
    /** Returns the optional encryption key, or {@code null} if not configured. */
    public String getEncryptionKey() { return encryptionKey; }
    /** Returns the data directory, or {@code null} to use the container default (/data). */
    public String getDataDir() { return dataDir; }

    public static Builder builder() { return new Builder(); }

    public static final class Builder {
        private String nodeId;
        private String host;
        private int port;
        private String availabilityZone;
        private String encryptionKey;
        private String dataDir;

        public Builder nodeId(String nodeId) { this.nodeId = nodeId; return this; }
        public Builder host(String host) { this.host = host; return this; }
        public Builder port(int port) { this.port = port; return this; }
        public Builder availabilityZone(String availabilityZone) {
            this.availabilityZone = availabilityZone;
            return this;
        }
        public Builder encryptionKey(String encryptionKey) {
            this.encryptionKey = encryptionKey;
            return this;
        }
        public Builder dataDir(String dataDir) { this.dataDir = dataDir; return this; }

        public StorageNodeConfig build() { return new StorageNodeConfig(this); }
    }
}

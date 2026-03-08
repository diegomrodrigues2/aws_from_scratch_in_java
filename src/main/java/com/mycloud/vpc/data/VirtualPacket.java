package com.mycloud.vpc.data;

/**
 * Immutable record representing a virtual network packet with L3/L4 fields.
 *
 * <p>Defensive copies of the {@code payload} byte array are made both on
 * construction and on access, preserving semantic immutability.
 */
public record VirtualPacket(
        String sourceIp,
        String destinationIp,
        String protocol,
        int sourcePort,
        int destinationPort,
        byte[] payload
) {
    /** Compact constructor — validates all fields and defensively copies payload. */
    public VirtualPacket {
        if (sourceIp == null || sourceIp.isBlank())
            throw new IllegalArgumentException("sourceIp must not be null or empty");
        if (destinationIp == null || destinationIp.isBlank())
            throw new IllegalArgumentException("destinationIp must not be null or empty");
        if (protocol == null || protocol.isBlank())
            throw new IllegalArgumentException("protocol must not be null or empty");
        if (sourcePort < 0 || sourcePort > 65535)
            throw new IllegalArgumentException("sourcePort must be 0-65535, got: " + sourcePort);
        if (destinationPort < 0 || destinationPort > 65535)
            throw new IllegalArgumentException("destinationPort must be 0-65535, got: " + destinationPort);
        payload = payload != null ? payload.clone() : new byte[0];
    }

    /** Returns a defensive copy of the payload to preserve immutability. */
    @Override
    public byte[] payload() {
        return payload.clone();
    }
}

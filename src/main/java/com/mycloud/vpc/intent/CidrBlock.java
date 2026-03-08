package com.mycloud.vpc.intent;

/**
 * Immutable value object representing a CIDR block (e.g. "10.0.0.0/16").
 * Encapsulates parsing, RFC 1918 validation, prefix-length validation,
 * containment, overlap, and IP address operations.
 *
 * <p>Requirements: 1.2, 1.3, 2.1, 2.2
 */
public record CidrBlock(String cidr, int networkAddress, int prefixLength) {

    // RFC 1918 private ranges as (network address, prefix length) pairs
    private static final int RFC1918_10_NETWORK   = ipToInt(10, 0, 0, 0);
    private static final int RFC1918_172_NETWORK  = ipToInt(172, 16, 0, 0);
    private static final int RFC1918_192_NETWORK  = ipToInt(192, 168, 0, 0);

    private static final int RFC1918_10_PREFIX  = 8;
    private static final int RFC1918_172_PREFIX = 12;
    private static final int RFC1918_192_PREFIX = 16;

    private static final int MIN_PREFIX_LENGTH = 16;
    private static final int MAX_PREFIX_LENGTH = 28;

    /**
     * Parses a CIDR string (e.g. "10.0.0.0/16") into a {@code CidrBlock}.
     *
     * @param cidr the CIDR notation string; must not be null
     * @return a validated {@code CidrBlock}
     * @throws IllegalArgumentException if the format is invalid or the network
     *         address bits beyond the prefix are non-zero
     */
    public static CidrBlock parse(String cidr) {
        if (cidr == null || cidr.isBlank()) {
            throw new IllegalArgumentException("CIDR must not be null or blank");
        }

        String[] parts = cidr.split("/", -1);
        if (parts.length != 2) {
            throw new IllegalArgumentException(
                    "Invalid CIDR format '" + cidr + "': expected 'a.b.c.d/prefix'");
        }

        int prefixLength = parsePrefixLength(parts[1], cidr);
        int networkAddress = parseIpAddress(parts[0], cidr);

        int mask = prefixLengthToMask(prefixLength);
        if ((networkAddress & ~mask) != 0) {
            throw new IllegalArgumentException(
                    "Invalid CIDR '" + cidr + "': host bits must be zero (network address must be "
                    + intToIp(networkAddress & mask) + "/" + prefixLength + ")");
        }

        return new CidrBlock(cidr, networkAddress, prefixLength);
    }

    /**
     * Returns {@code true} if this CIDR block is fully contained within {@code parent}.
     * A block is contained in itself.
     */
    public boolean isContainedIn(CidrBlock parent) {
        if (parent.prefixLength > this.prefixLength) {
            return false;
        }
        int parentMask = prefixLengthToMask(parent.prefixLength);
        return (this.networkAddress & parentMask) == parent.networkAddress;
    }

    /**
     * Returns {@code true} if this CIDR block shares any addresses with {@code other}.
     */
    public boolean overlaps(CidrBlock other) {
        int shorterPrefix = Math.min(this.prefixLength, other.prefixLength);
        int mask = prefixLengthToMask(shorterPrefix);
        return (this.networkAddress & mask) == (other.networkAddress & mask);
    }

    /**
     * Returns {@code true} if this block belongs to one of the RFC 1918 private ranges:
     * 10.0.0.0/8, 172.16.0.0/12, or 192.168.0.0/16.
     */
    public boolean isRfc1918() {
        return isContainedInRange(RFC1918_10_NETWORK, RFC1918_10_PREFIX)
                || isContainedInRange(RFC1918_172_NETWORK, RFC1918_172_PREFIX)
                || isContainedInRange(RFC1918_192_NETWORK, RFC1918_192_PREFIX);
    }

    /**
     * Returns {@code true} if the prefix length is between /16 and /28 inclusive.
     */
    public boolean hasValidPrefixLength() {
        return prefixLength >= MIN_PREFIX_LENGTH && prefixLength <= MAX_PREFIX_LENGTH;
    }

    /**
     * Returns {@code true} if the given IP address (as a 32-bit int) falls within this block.
     */
    public boolean containsIp(int ipAddress) {
        int mask = prefixLengthToMask(prefixLength);
        return (ipAddress & mask) == networkAddress;
    }

    /**
     * Returns the total number of addresses in this block: 2^(32 - prefixLength).
     */
    public int totalAddresses() {
        return 1 << (32 - prefixLength);
    }

    /**
     * Returns the broadcast address (last address) of this block as a 32-bit int.
     */
    public int broadcastAddress() {
        int hostBits = 32 - prefixLength;
        int hostMask = (hostBits == 32) ? 0xFFFFFFFF : (1 << hostBits) - 1;
        return networkAddress | hostMask;
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private boolean isContainedInRange(int rangeNetwork, int rangePrefix) {
        int mask = prefixLengthToMask(rangePrefix);
        return (this.networkAddress & mask) == rangeNetwork;
    }

    /**
     * Converts a prefix length (0–32) to a 32-bit subnet mask.
     * e.g. 24 → 0xFFFFFF00
     */
    static int prefixLengthToMask(int prefix) {
        if (prefix == 0) return 0;
        if (prefix == 32) return 0xFFFFFFFF;
        return 0xFFFFFFFF << (32 - prefix);
    }

    private static int parsePrefixLength(String prefixStr, String originalCidr) {
        int prefix;
        try {
            prefix = Integer.parseInt(prefixStr.trim());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(
                    "Invalid CIDR '" + originalCidr + "': prefix '" + prefixStr + "' is not a number");
        }
        if (prefix < 0 || prefix > 32) {
            throw new IllegalArgumentException(
                    "Invalid CIDR '" + originalCidr + "': prefix length " + prefix
                    + " is out of range [0, 32]");
        }
        return prefix;
    }

    private static int parseIpAddress(String ipStr, String originalCidr) {
        String[] octets = ipStr.split("\\.", -1);
        if (octets.length != 4) {
            throw new IllegalArgumentException(
                    "Invalid CIDR '" + originalCidr + "': IP address '" + ipStr
                    + "' must have exactly 4 octets");
        }
        int result = 0;
        for (int i = 0; i < 4; i++) {
            int octet;
            try {
                octet = Integer.parseInt(octets[i].trim());
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException(
                        "Invalid CIDR '" + originalCidr + "': octet '" + octets[i] + "' is not a number");
            }
            if (octet < 0 || octet > 255) {
                throw new IllegalArgumentException(
                        "Invalid CIDR '" + originalCidr + "': octet " + octet
                        + " is out of range [0, 255]");
            }
            result = (result << 8) | octet;
        }
        return result;
    }

    private static int ipToInt(int a, int b, int c, int d) {
        return (a << 24) | (b << 16) | (c << 8) | d;
    }

    /** Converts a 32-bit int back to dotted-decimal notation. */
    public static String intToIp(int ip) {
        return ((ip >>> 24) & 0xFF) + "."
                + ((ip >>> 16) & 0xFF) + "."
                + ((ip >>> 8) & 0xFF) + "."
                + (ip & 0xFF);
    }
}

package com.mycloud.vpc.control;

/**
 * Maps (VNI, privateIp) → hostId for overlay forwarding.
 * Immutable snapshot of a resolved adjacency entry in the MappingService.
 *
 * <p>Requirements: 7.1, 7.6
 */
public record MappingEntry(int vni, String privateIp, String hostId, long updatedAt) {}

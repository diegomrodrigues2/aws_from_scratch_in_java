package com.mycloud.compute.network;

import java.util.List;

/**
 * Elastic Network Interface — virtual network interface with its own identity.
 * {@code publicIpAddress} is nullable (not all instances have a public IP).
 */
public record ENI(
        String eniId,
        String instanceId,
        String subnetId,
        String vpcId,
        String availabilityZone,
        String privateIpAddress,
        String publicIpAddress,
        String macAddress,
        List<String> securityGroupIds,
        boolean isPrimary,
        long createdAt
) {}

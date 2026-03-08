package com.mycloud.compute.metadata;

import java.util.List;

/**
 * Complete identity and configuration profile of an instance, served by IMDS.
 * {@code publicIpAddress}, {@code iamRole}, and {@code userData} are nullable.
 */
public record MetadataProfile(
        String instanceId,
        String instanceType,
        String availabilityZone,
        String region,
        String privateIpAddress,
        String publicIpAddress,
        String macAddress,
        List<String> securityGroups,
        String iamRole,
        String userData,
        long version
) {}

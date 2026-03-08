package com.mycloud.compute.instance;

/**
 * Immutable definition of a compute shape (vCPU, memory, hardware profile).
 */
public record InstanceType(
        String typeId,
        int vCPUs,
        long memoryMB,
        String architecture,
        String hardwareProfile
) {}

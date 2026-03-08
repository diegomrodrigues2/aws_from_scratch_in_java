package com.mycloud.compute.agent;

import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.metadata.MetadataProfile;

import java.util.List;
import java.util.Map;

/**
 * Declarative, versioned, idempotent contract sent by the ControlPlane to the HostAgent.
 * The HostAgent reconciles the real state of the instance toward this desired spec.
 */
public record DesiredInstanceSpec(
        String instanceId,
        long version,
        int vCPUs,
        long memoryMB,
        String imageRef,
        List<String> volumes,
        List<String> enis,
        MetadataProfile metadataProfile,
        InstanceState desiredState,
        Map<String, String> bootParams
) {}

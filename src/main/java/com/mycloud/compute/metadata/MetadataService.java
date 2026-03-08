package com.mycloud.compute.metadata;

import com.mycloud.compute.instance.InstanceAggregate;
import com.mycloud.compute.network.ENI;

import java.util.concurrent.ConcurrentHashMap;

/**
 * Generates and maintains {@link MetadataProfile} instances for compute instances.
 *
 * <p>Supports hot-reload: the ControlPlane can push an updated profile via
 * {@link #updateProfile} and the IMDS will serve the new data immediately,
 * without restarting the instance.
 *
 * Requirements: 8.1, 8.2, 8.7, 8.8
 */
public class MetadataService {

    private final ConcurrentHashMap<String, MetadataProfile> profiles = new ConcurrentHashMap<>();

    /**
     * Builds a {@link MetadataProfile} from the current state of an {@link InstanceAggregate}.
     *
     * @param instance the aggregate whose metadata should be generated
     * @return a freshly built MetadataProfile
     */
    public MetadataProfile generateProfile(InstanceAggregate instance) {
        ENI primaryEni = instance.getNetwork().getPrimaryEni();

        return new MetadataProfile(
                instance.getInstanceId().getValue(),
                instance.getCompute().getInstanceType().typeId(),
                instance.getAvailabilityZone(),
                instance.getRegion(),
                primaryEni.privateIpAddress(),
                primaryEni.publicIpAddress(),
                primaryEni.macAddress(),
                primaryEni.securityGroupIds(),
                null,   // iamRole — not implemented in this phase
                null,   // userData — not in scope
                System.currentTimeMillis()
        );
    }

    /**
     * Stores or replaces the metadata profile for the given instance (hot-reload).
     *
     * @param instanceId the instance whose profile is being updated
     * @param profile    the new profile to serve
     */
    public void updateProfile(String instanceId, MetadataProfile profile) {
        profiles.put(instanceId, profile);
    }

    /**
     * Retrieves the current metadata profile for the given instance.
     *
     * @param instanceId the instance to look up
     * @return the stored profile, or {@code null} if none has been registered
     */
    public MetadataProfile getProfile(String instanceId) {
        return profiles.get(instanceId);
    }
}

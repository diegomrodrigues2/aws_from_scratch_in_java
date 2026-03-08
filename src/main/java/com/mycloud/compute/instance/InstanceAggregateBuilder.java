package com.mycloud.compute.instance;

import com.mycloud.compute.network.ENI;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.Volume;

import java.util.Map;

/**
 * Builder (GoF) for step-by-step construction of an {@link InstanceAggregate}.
 * Validates cross-component consistency before building:
 * <ul>
 *   <li>AZ of the primary ENI's Subnet == AZ of all Volumes == declared AZ</li>
 *   <li>InstanceType architecture is compatible with the Image architecture</li>
 *   <li>At least one primary ENI is present</li>
 *   <li>At least one BlockDeviceMapping (root disk) is present</li>
 * </ul>
 * Requirements: 10.3, 10.4, 10.5, 10.7
 */
public final class InstanceAggregateBuilder {

    // Fields accessed package-privately by InstanceAggregate
    InstanceId instanceId;
    String accountId;
    String region;
    String availabilityZone;
    ComputeComponent compute;
    NetworkComponent network;
    StorageComponent storage;
    ContextComponent context;
    Map<String, String> tags;
    long createdAt;

    // Held separately for validation before components are built
    private InstanceType instanceType;
    private Image image;

    public InstanceAggregateBuilder instanceId(InstanceId instanceId) {
        this.instanceId = instanceId;
        return this;
    }

    public InstanceAggregateBuilder accountId(String accountId) {
        this.accountId = accountId;
        return this;
    }

    public InstanceAggregateBuilder region(String region) {
        this.region = region;
        return this;
    }

    public InstanceAggregateBuilder availabilityZone(String availabilityZone) {
        this.availabilityZone = availabilityZone;
        return this;
    }

    public InstanceAggregateBuilder compute(ComputeComponent compute) {
        this.compute = compute;
        return this;
    }

    public InstanceAggregateBuilder network(NetworkComponent network) {
        this.network = network;
        return this;
    }

    public InstanceAggregateBuilder storage(StorageComponent storage) {
        this.storage = storage;
        return this;
    }

    public InstanceAggregateBuilder context(ContextComponent context) {
        this.context = context;
        return this;
    }

    public InstanceAggregateBuilder tags(Map<String, String> tags) {
        this.tags = tags;
        return this;
    }

    public InstanceAggregateBuilder createdAt(long createdAt) {
        this.createdAt = createdAt;
        return this;
    }

    /**
     * Stores the InstanceType for architecture compatibility validation.
     * Must match the InstanceType inside the ComputeComponent.
     */
    public InstanceAggregateBuilder instanceType(InstanceType instanceType) {
        this.instanceType = instanceType;
        return this;
    }

    /**
     * Stores the Image for architecture compatibility validation.
     */
    public InstanceAggregateBuilder image(Image image) {
        this.image = image;
        return this;
    }

    /**
     * Builds the {@link InstanceAggregate} after validating all consistency rules.
     *
     * @throws IllegalStateException if any required field is missing or consistency check fails
     */
    public InstanceAggregate build() {
        validateRequiredFields();
        validatePrimaryEni();
        validateRootDisk();
        validateAzConsistency();
        validateArchitectureCompatibility();
        return new InstanceAggregate(this);
    }

    // ── Validation helpers ───────────────────────────────────────────────────

    private void validateRequiredFields() {
        if (instanceId == null) throw new IllegalStateException("instanceId is required");
        if (accountId == null || accountId.isBlank()) throw new IllegalStateException("accountId is required");
        if (region == null || region.isBlank()) throw new IllegalStateException("region is required");
        if (availabilityZone == null || availabilityZone.isBlank()) throw new IllegalStateException("availabilityZone is required");
        if (compute == null) throw new IllegalStateException("compute component is required");
        if (network == null) throw new IllegalStateException("network component is required");
        if (storage == null) throw new IllegalStateException("storage component is required");
        if (context == null) throw new IllegalStateException("context component is required");
    }

    private void validatePrimaryEni() {
        boolean hasPrimary = network.getEnis().stream().anyMatch(ENI::isPrimary);
        if (!hasPrimary) {
            throw new IllegalStateException(
                    "InstanceAggregate requires at least one primary ENI, but none was found");
        }
    }

    private void validateRootDisk() {
        if (storage.getBlockDeviceMappings().isEmpty()) {
            throw new IllegalStateException(
                    "InstanceAggregate requires at least one BlockDeviceMapping (root disk), but none was found");
        }
    }

    /**
     * Validates that the AZ of the primary ENI, all Volumes and the declared
     * availabilityZone are identical. Requirement 10.7
     */
    private void validateAzConsistency() {
        String declaredAz = availabilityZone;

        // Check primary ENI AZ
        ENI primaryEni = network.getPrimaryEni();
        if (!declaredAz.equals(primaryEni.availabilityZone())) {
            throw new IllegalStateException(
                    "AZ mismatch: declared AZ '" + declaredAz
                    + "' differs from primary ENI AZ '" + primaryEni.availabilityZone() + "'");
        }

        // Check all volumes AZ
        for (Volume volume : storage.getVolumes()) {
            if (!declaredAz.equals(volume.availabilityZone())) {
                throw new IllegalStateException(
                        "AZ mismatch: declared AZ '" + declaredAz
                        + "' differs from volume '" + volume.volumeId()
                        + "' AZ '" + volume.availabilityZone() + "'");
            }
        }
    }

    /**
     * Validates that the InstanceType architecture is compatible with the Image
     * architecture when both are provided. Requirement 10.4
     */
    private void validateArchitectureCompatibility() {
        if (instanceType == null || image == null) return; // optional validation
        if (!instanceType.architecture().equalsIgnoreCase(image.architecture())) {
            throw new IllegalStateException(
                    "Architecture mismatch: InstanceType '" + instanceType.typeId()
                    + "' requires '" + instanceType.architecture()
                    + "' but Image '" + image.imageId()
                    + "' has architecture '" + image.architecture() + "'");
        }
    }
}

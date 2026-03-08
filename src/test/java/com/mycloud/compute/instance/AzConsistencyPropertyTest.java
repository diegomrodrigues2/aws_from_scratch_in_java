package com.mycloud.compute.instance;

import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Volume;
import com.mycloud.compute.storage.VolumeState;
import net.jqwik.api.*;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Property-based test for the AZ consistency invariant of InstanceAggregate.
 *
 * <p><b>Property 9:</b> For every valid InstanceAggregate, the AZ of the
 * ComputeComponent, the AZ of the primary ENI in the NetworkComponent, and
 * the AZ of every Volume in the StorageComponent are all identical.
 *
 * <p><b>Validates: Requirement 10.7</b>
 */
class AzConsistencyPropertyTest {

    private static final String REGION = "us-east-1";
    private static final String ACCOUNT = "acc-test";

    /** A small set of representative AZ names to generate from. */
    @Provide
    Arbitrary<String> availabilityZones() {
        return Arbitraries.of(
                "us-east-1a", "us-east-1b", "us-east-1c",
                "us-west-2a", "eu-central-1a", "ap-southeast-1a"
        );
    }

    /** Number of extra (non-root) volumes to attach: 0–3. */
    @Provide
    Arbitrary<Integer> extraVolumeCount() {
        return Arbitraries.integers().between(0, 3);
    }

    /**
     * Property 9: For every valid InstanceAggregate built with a consistent AZ,
     * the AZ exposed by the aggregate, the AZ of the primary ENI, and the AZ of
     * every Volume are all equal.
     */
    @Property(tries = 200)
    void validAggregate_azIsConsistentAcrossAllComponents(
            @ForAll("availabilityZones") String az,
            @ForAll("extraVolumeCount") int extraVolumes) {

        InstanceAggregate instance = buildValidAggregate(az, extraVolumes);

        String computeAz = instance.getAvailabilityZone();
        String eniAz = instance.getNetwork().getPrimaryEni().availabilityZone();

        // Compute AZ matches declared AZ
        assertEquals(az, computeAz,
                "ComputeComponent AZ '" + computeAz + "' differs from declared AZ '" + az + "'");

        // Primary ENI AZ matches declared AZ
        assertEquals(az, eniAz,
                "Primary ENI AZ '" + eniAz + "' differs from declared AZ '" + az + "'");

        // Every volume AZ matches declared AZ
        for (Volume vol : instance.getStorage().getVolumes()) {
            assertEquals(az, vol.availabilityZone(),
                    "Volume '" + vol.volumeId() + "' AZ '" + vol.availabilityZone()
                    + "' differs from declared AZ '" + az + "'");
        }
    }

    // ── Helper ───────────────────────────────────────────────────────────────

    private InstanceAggregate buildValidAggregate(String az, int extraVolumeCount) {
        InstanceType type = new InstanceType("t3.micro", 2, 1024, "x86_64", "general");

        ENI primaryEni = new ENI("eni-0", "i-0", "subnet-0", "vpc-0", az,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());

        // Root volume
        Volume rootVol = new Volume("vol-0", ACCOUNT, az, 8, "gp2", null, "/dev/sda1",
                VolumeState.AVAILABLE, null, System.currentTimeMillis());
        BlockDeviceMapping rootBdm = new BlockDeviceMapping("/dev/sda1", "vol-0", null, 8, "gp2", true);

        // Extra volumes — all in the same AZ
        List<Volume> allVolumes = new ArrayList<>();
        List<BlockDeviceMapping> allBdms = new ArrayList<>();
        allVolumes.add(rootVol);
        allBdms.add(rootBdm);
        for (int i = 1; i <= extraVolumeCount; i++) {
            allVolumes.add(new Volume("vol-" + i, ACCOUNT, az, 20, "gp2", null,
                    "/dev/sd" + (char) ('b' + i - 1), VolumeState.AVAILABLE, null, System.currentTimeMillis()));
            allBdms.add(new BlockDeviceMapping("/dev/sd" + (char) ('b' + i - 1),
                    "vol-" + i, null, 20, "gp2", false));
        }

        MetadataProfile mp = new MetadataProfile("i-0", "t3.micro", az, REGION,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), null, null, 1);

        return new InstanceAggregateBuilder()
                .instanceId(InstanceId.generate())
                .accountId(ACCOUNT)
                .region(REGION)
                .availabilityZone(az)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(primaryEni)))
                .storage(new StorageComponent(allBdms, allVolumes))
                .context(new ContextComponent(mp, true))
                .build();
    }
}

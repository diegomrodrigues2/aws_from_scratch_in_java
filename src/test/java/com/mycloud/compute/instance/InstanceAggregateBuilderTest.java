package com.mycloud.compute.instance;

import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.Volume;
import com.mycloud.compute.storage.VolumeState;
import com.mycloud.compute.lifecycle.InstanceState;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link InstanceAggregateBuilder}.
 * Requirements: 10.3, 10.4, 10.5, 10.7
 */
class InstanceAggregateBuilderTest {

    private static final String AZ = "us-east-1a";
    private static final String REGION = "us-east-1";
    private static final String ACCOUNT = "acc-123";

    // ── Fixtures ─────────────────────────────────────────────────────────────

    private InstanceType x86Type() {
        return new InstanceType("t3.micro", 2, 1024, "x86_64", "general");
    }

    private InstanceType arm64Type() {
        return new InstanceType("t4g.micro", 2, 1024, "arm64", "general");
    }

    private Image x86Image() {
        return new Image("ami-x86", "linux-x86", "x86 image", "x86_64", 8, "owner", System.currentTimeMillis());
    }

    private Image arm64Image() {
        return new Image("ami-arm", "linux-arm", "arm image", "arm64", 8, "owner", System.currentTimeMillis());
    }

    private ENI primaryEni(String az) {
        return new ENI("eni-1", "i-1", "subnet-1", "vpc-1", az,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());
    }

    private ENI nonPrimaryEni(String az) {
        return new ENI("eni-2", "i-1", "subnet-1", "vpc-1", az,
                "10.0.0.2", null, "02:00:00:00:00:02", List.of(), false, System.currentTimeMillis());
    }

    private Volume volume(String az) {
        return new Volume("vol-1", ACCOUNT, az, 8, "gp2", null, "/dev/sda1",
                VolumeState.AVAILABLE, null, System.currentTimeMillis());
    }

    private BlockDeviceMapping rootDisk() {
        return new BlockDeviceMapping("/dev/sda1", "vol-1", null, 8, "gp2", true);
    }

    private MetadataProfile metadataProfile() {
        return new MetadataProfile("i-1", "t3.micro", AZ, REGION,
                "10.0.0.1", null, "02:00:00:00:00:01", List.of(), null, null, 1);
    }

    private InstanceAggregateBuilder validBuilder() {
        InstanceType type = x86Type();
        return new InstanceAggregateBuilder()
                .instanceId(InstanceId.generate())
                .accountId(ACCOUNT)
                .region(REGION)
                .availabilityZone(AZ)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(primaryEni(AZ))))
                .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                .context(new ContextComponent(metadataProfile(), true))
                .instanceType(type)
                .image(x86Image())
                .tags(Map.of("env", "test"));
    }

    // ── Happy path ────────────────────────────────────────────────────────────

    @Test
    void build_withAllValidComponents_succeeds() {
        InstanceAggregate instance = validBuilder().build();

        assertNotNull(instance);
        assertEquals(InstanceState.PENDING, instance.getState());
        assertEquals(ACCOUNT, instance.getAccountId());
        assertEquals(REGION, instance.getRegion());
        assertEquals(AZ, instance.getAvailabilityZone());
    }

    @Test
    void build_initialStateIsPending() {
        InstanceAggregate instance = validBuilder().build();
        assertEquals(InstanceState.PENDING, instance.getState());
    }

    @Test
    void build_toSummary_returnsCorrectProjection() {
        InstanceAggregate instance = validBuilder().build();
        InstanceSummary summary = instance.toSummary();

        assertEquals(ACCOUNT, summary.accountId());
        assertEquals(REGION, summary.region());
        assertEquals(AZ, summary.availabilityZone());
        assertEquals(InstanceState.PENDING, summary.state());
        assertEquals("t3.micro", summary.instanceTypeId());
        assertEquals(2, summary.vCPUs());
        assertEquals(1024, summary.memoryMB());
        assertEquals("10.0.0.1", summary.privateIpAddress());
    }

    @Test
    void build_lifecycleHistoryStartsEmpty() {
        InstanceAggregate instance = validBuilder().build();
        assertTrue(instance.getLifecycleHistory().isEmpty());
    }

    @Test
    void build_tagsArePreserved() {
        InstanceAggregate instance = validBuilder().build();
        assertEquals("test", instance.getTags().get("env"));
    }

    // ── AZ consistency validation — Requirement 10.7 ─────────────────────────

    @Test
    void build_withEniInDifferentAz_throwsIllegalState() {
        InstanceType type = x86Type();
        ENI wrongAzEni = primaryEni("us-west-2a");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                new InstanceAggregateBuilder()
                        .instanceId(InstanceId.generate())
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .compute(new ComputeComponent(type, 2, 1024, "mock"))
                        .network(new NetworkComponent(List.of(wrongAzEni)))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                        .context(new ContextComponent(metadataProfile(), true))
                        .build()
        );

        assertTrue(ex.getMessage().contains("AZ mismatch"));
    }

    @Test
    void build_withVolumeInDifferentAz_throwsIllegalState() {
        InstanceType type = x86Type();
        Volume wrongAzVolume = volume("eu-central-1a");

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                new InstanceAggregateBuilder()
                        .instanceId(InstanceId.generate())
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .compute(new ComputeComponent(type, 2, 1024, "mock"))
                        .network(new NetworkComponent(List.of(primaryEni(AZ))))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(wrongAzVolume)))
                        .context(new ContextComponent(metadataProfile(), true))
                        .build()
        );

        assertTrue(ex.getMessage().contains("AZ mismatch"));
        assertTrue(ex.getMessage().contains("vol-1"));
    }

    // ── Architecture compatibility — Requirement 10.4 ────────────────────────

    @Test
    void build_withIncompatibleArchitecture_throwsIllegalState() {
        InstanceType arm = arm64Type();

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                new InstanceAggregateBuilder()
                        .instanceId(InstanceId.generate())
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .compute(new ComputeComponent(arm, 2, 1024, "mock"))
                        .network(new NetworkComponent(List.of(primaryEni(AZ))))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                        .context(new ContextComponent(metadataProfile(), true))
                        .instanceType(arm)
                        .image(x86Image())   // x86 image with arm64 type → mismatch
                        .build()
        );

        assertTrue(ex.getMessage().contains("Architecture mismatch"));
        assertTrue(ex.getMessage().contains("arm64"));
        assertTrue(ex.getMessage().contains("x86_64"));
    }

    @Test
    void build_withMatchingArchitecture_succeeds() {
        InstanceType arm = arm64Type();
        assertDoesNotThrow(() ->
                new InstanceAggregateBuilder()
                        .instanceId(InstanceId.generate())
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .compute(new ComputeComponent(arm, 2, 1024, "mock"))
                        .network(new NetworkComponent(List.of(primaryEni(AZ))))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                        .context(new ContextComponent(metadataProfile(), true))
                        .instanceType(arm)
                        .image(arm64Image())
                        .build()
        );
    }

    // ── Primary ENI validation — Requirement 10.5 ────────────────────────────

    @Test
    void build_withNoPrimaryEni_throwsIllegalState() {
        InstanceType type = x86Type();

        IllegalStateException ex = assertThrows(IllegalStateException.class, () ->
                new InstanceAggregateBuilder()
                        .instanceId(InstanceId.generate())
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .compute(new ComputeComponent(type, 2, 1024, "mock"))
                        .network(new NetworkComponent(List.of(nonPrimaryEni(AZ))))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                        .context(new ContextComponent(metadataProfile(), true))
                        .build()
        );

        assertTrue(ex.getMessage().contains("primary ENI"));
    }

    // ── Root disk validation — Requirement 10.5 ──────────────────────────────

    @Test
    void build_withNoBlockDeviceMapping_throwsIllegalState() {
        // StorageComponent itself rejects empty blockDeviceMappings
        assertThrows(IllegalArgumentException.class, () ->
                new StorageComponent(List.of(), List.of(volume(AZ)))
        );
    }

    // ── Required fields ───────────────────────────────────────────────────────

    @Test
    void build_withoutInstanceId_throwsIllegalState() {
        InstanceType type = x86Type();
        assertThrows(IllegalStateException.class, () ->
                new InstanceAggregateBuilder()
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .compute(new ComputeComponent(type, 2, 1024, "mock"))
                        .network(new NetworkComponent(List.of(primaryEni(AZ))))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                        .context(new ContextComponent(metadataProfile(), true))
                        .build()
        );
    }

    @Test
    void build_withoutComputeComponent_throwsIllegalState() {
        assertThrows(IllegalStateException.class, () ->
                new InstanceAggregateBuilder()
                        .instanceId(InstanceId.generate())
                        .accountId(ACCOUNT)
                        .region(REGION)
                        .availabilityZone(AZ)
                        .network(new NetworkComponent(List.of(primaryEni(AZ))))
                        .storage(new StorageComponent(List.of(rootDisk()), List.of(volume(AZ))))
                        .context(new ContextComponent(metadataProfile(), true))
                        .build()
        );
    }
}

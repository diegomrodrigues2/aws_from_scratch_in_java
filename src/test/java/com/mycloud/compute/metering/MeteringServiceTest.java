package com.mycloud.compute.metering;

import com.mycloud.compute.instance.*;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.LifecycleEvent;
import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.repository.InMemoryInstanceRepository;
import com.mycloud.compute.repository.InMemoryUsageRecordRepository;
import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.Volume;
import com.mycloud.compute.storage.VolumeState;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link MeteringService}.
 * Requirements: 9.1, 9.2, 9.10
 */
class MeteringServiceTest {

    private static final String ACCOUNT_ID = "acc-001";
    private static final String AZ = "us-east-1a";
    private static final String REGION = "us-east-1";

    private InMemoryUsageRecordRepository usageRepo;
    private InMemoryInstanceRepository instanceRepo;
    private MeteringService meteringService;

    @BeforeEach
    void setUp() {
        usageRepo = new InMemoryUsageRecordRepository();
        instanceRepo = new InMemoryInstanceRepository();
        MetricsCollector metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());
        meteringService = new MeteringService(usageRepo, instanceRepo, metricsCollector);
    }

    // ── Helpers ──────────────────────────────────────────────────────────────

    private InstanceAggregate buildInstance(String instanceId, String publicIp, int volumeCount) {
        InstanceType type = new InstanceType("t3.micro", 2, 1024, "x86_64", "general");
        ENI eni = new ENI("eni-" + instanceId, instanceId, "subnet-1", "vpc-1", AZ,
                "10.0.0.1", publicIp, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());

        List<Volume> volumes = new java.util.ArrayList<>();
        List<BlockDeviceMapping> bdms = new java.util.ArrayList<>();
        for (int i = 0; i < volumeCount; i++) {
            String volId = "vol-" + i + "-" + instanceId;
            volumes.add(new Volume(volId, ACCOUNT_ID, AZ, 8, "gp2", instanceId,
                    "/dev/sd" + (char) ('a' + i), VolumeState.IN_USE, null, System.currentTimeMillis()));
            bdms.add(new BlockDeviceMapping("/dev/sd" + (char) ('a' + i), volId, null, 8, "gp2", true));
        }

        MetadataProfile mp = new MetadataProfile(instanceId, "t3.micro", AZ, REGION,
                "10.0.0.1", publicIp, "02:00:00:00:00:01", List.of("sg-1"), null, null, 1);
        Image image = new Image("ami-1", "test", "test image", "x86_64", 8, "owner-1", System.currentTimeMillis());

        InstanceAggregate instance = new InstanceAggregateBuilder()
                .instanceId(InstanceId.of(instanceId))
                .accountId(ACCOUNT_ID)
                .region(REGION)
                .availabilityZone(AZ)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(eni)))
                .storage(new StorageComponent(bdms, volumes))
                .context(new ContextComponent(mp, true))
                .instanceType(type)
                .image(image)
                .tags(Map.of())
                .build();

        instance.setState(InstanceState.RUNNING);
        return instance;
    }

    private LifecycleEvent event(String instanceId, InstanceState from, InstanceState to, long timestamp) {
        return new LifecycleEvent(UUID.randomUUID().toString(), instanceId, from, to, timestamp, "test");
    }

    // ── 1. Start tracking on RUNNING entry ───────────────────────────────────

    @Test
    void enteringRunning_doesNotEmitUsageRecord() {
        String instanceId = "i-abc001";
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, 1000L));

        assertTrue(usageRepo.findByInstanceId(instanceId).isEmpty(),
                "No UsageRecord should be emitted when entering RUNNING");
    }

    // ── 2. Emit UsageRecord on RUNNING exit ──────────────────────────────────

    @Test
    void exitingRunning_emitsInstanceUsageRecord() {
        String instanceId = "i-abc002";
        long startMs = 1_000_000L;
        long endMs = startMs + 120_000L; // 120 seconds

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, endMs));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        assertFalse(records.isEmpty(), "At least one UsageRecord should be emitted");

        UsageRecord instanceRecord = records.stream()
                .filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING)
                .findFirst()
                .orElseThrow(() -> new AssertionError("No INSTANCE_RUNNING record found"));

        assertEquals(instanceId, instanceRecord.instanceId());
        assertEquals(startMs, instanceRecord.startTimestamp());
        assertEquals(endMs, instanceRecord.endTimestamp());
        assertEquals(120L, instanceRecord.quantity());
        assertEquals("seconds", instanceRecord.unit());
    }

    // ── 3. Minimum 60-second billing ─────────────────────────────────────────

    @Test
    void shortRunningDuration_billsMinimum60Seconds() {
        String instanceId = "i-abc003";
        long startMs = 2_000_000L;
        long endMs = startMs + 10_000L; // only 10 seconds

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, endMs));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        UsageRecord instanceRecord = records.stream()
                .filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING)
                .findFirst()
                .orElseThrow();

        assertEquals(MeteringService.MIN_BILLING_SECONDS, instanceRecord.quantity(),
                "Duration below 60s should be billed as 60s minimum");
        assertEquals("true", instanceRecord.metadata().get("billingAdjusted"),
                "billingAdjusted flag should be set when minimum is applied");
    }

    @Test
    void exactlyMinimumDuration_isNotAdjusted() {
        String instanceId = "i-abc004";
        long startMs = 3_000_000L;
        long endMs = startMs + 60_000L; // exactly 60 seconds

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, endMs));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        UsageRecord instanceRecord = records.stream()
                .filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING)
                .findFirst()
                .orElseThrow();

        assertEquals(60L, instanceRecord.quantity());
        assertEquals("false", instanceRecord.metadata().get("billingAdjusted"));
    }

    // ── 4. Volume and public IP records ──────────────────────────────────────

    @Test
    void instanceWithVolumesAndPublicIp_emitsAllResourceRecords() {
        String instanceId = "i-abc005";
        InstanceAggregate instance = buildInstance(instanceId, "54.1.2.3", 2);
        instanceRepo.save(instance);

        long startMs = 4_000_000L;
        long endMs = startMs + 120_000L;

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, endMs));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);

        long instanceRecords = records.stream().filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING).count();
        long volumeRecords = records.stream().filter(r -> r.resourceType() == UsageType.VOLUME_ATTACHED).count();
        long ipRecords = records.stream().filter(r -> r.resourceType() == UsageType.PUBLIC_IP_ALLOCATED).count();

        assertEquals(1, instanceRecords, "Should emit 1 INSTANCE_RUNNING record");
        assertEquals(2, volumeRecords, "Should emit 1 VOLUME_ATTACHED record per volume");
        assertEquals(1, ipRecords, "Should emit 1 PUBLIC_IP_ALLOCATED record");
    }

    @Test
    void instanceWithoutPublicIp_doesNotEmitIpRecord() {
        String instanceId = "i-abc006";
        InstanceAggregate instance = buildInstance(instanceId, null, 1);
        instanceRepo.save(instance);

        long startMs = 5_000_000L;
        long endMs = startMs + 120_000L;

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, endMs));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        long ipRecords = records.stream().filter(r -> r.resourceType() == UsageType.PUBLIC_IP_ALLOCATED).count();

        assertEquals(0, ipRecords, "No PUBLIC_IP_ALLOCATED record when instance has no public IP");
    }

    // ── 5. Retroactive records for measurement gaps ───────────────────────────

    @Test
    void exitRunningWithoutPriorEntry_generatesRetroactiveRecord() {
        String instanceId = "i-abc007";
        long endMs = 6_000_000L;

        // Simulate exit from RUNNING without a prior entry event (gap scenario)
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, endMs));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        assertEquals(1, records.size(), "Should generate exactly one retroactive record");

        UsageRecord retroRecord = records.get(0);
        assertEquals(UsageType.INSTANCE_RUNNING, retroRecord.resourceType());
        assertEquals(MeteringService.MIN_BILLING_SECONDS, retroRecord.quantity());
        assertEquals("true", retroRecord.metadata().get("retroactive"),
                "Record should be marked as retroactive");
        assertEquals(endMs - MeteringService.MIN_BILLING_SECONDS * 1000L, retroRecord.startTimestamp());
        assertEquals(endMs, retroRecord.endTimestamp());
    }

    @Test
    void reconcileGaps_fillsMissingMeasurementPeriod() {
        String instanceId = "i-abc008";
        long startMs = 7_000_000L;
        long currentMs = startMs + 200_000L; // 200 seconds later, no records yet

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));

        // No exit event — simulate gap reconciliation
        meteringService.reconcileGaps(currentMs);

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        assertFalse(records.isEmpty(), "reconcileGaps should produce at least one retroactive record");

        UsageRecord gapRecord = records.get(0);
        assertEquals("true", gapRecord.metadata().get("retroactive"));
        assertEquals("gap-reconciliation", gapRecord.metadata().get("reason"));
    }

    // ── 6. Non-RUNNING transitions are ignored ────────────────────────────────

    @Test
    void nonRunningTransitions_doNotEmitRecords() {
        String instanceId = "i-abc009";

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.STOPPING, InstanceState.STOPPED, 1000L));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.STOPPED, InstanceState.SHUTTING_DOWN, 2000L));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.SHUTTING_DOWN, InstanceState.TERMINATED, 3000L));

        assertTrue(usageRepo.findByInstanceId(instanceId).isEmpty(),
                "Transitions not involving RUNNING should not emit UsageRecords");
    }

    // ── 7. Multiple instances tracked independently ───────────────────────────

    @Test
    void multipleInstances_trackedIndependently() {
        String id1 = "i-multi001";
        String id2 = "i-multi002";
        long start1 = 10_000_000L;
        long start2 = 10_005_000L;
        long end1 = start1 + 90_000L;
        long end2 = start2 + 120_000L;

        meteringService.onLifecycleEvent(event(id1, InstanceState.PENDING, InstanceState.RUNNING, start1));
        meteringService.onLifecycleEvent(event(id2, InstanceState.PENDING, InstanceState.RUNNING, start2));
        meteringService.onLifecycleEvent(event(id1, InstanceState.RUNNING, InstanceState.STOPPING, end1));
        meteringService.onLifecycleEvent(event(id2, InstanceState.RUNNING, InstanceState.STOPPING, end2));

        List<UsageRecord> records1 = usageRepo.findByInstanceId(id1);
        List<UsageRecord> records2 = usageRepo.findByInstanceId(id2);

        assertFalse(records1.isEmpty(), "Instance 1 should have usage records");
        assertFalse(records2.isEmpty(), "Instance 2 should have usage records");

        UsageRecord r1 = records1.stream().filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING).findFirst().orElseThrow();
        UsageRecord r2 = records2.stream().filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING).findFirst().orElseThrow();

        assertEquals(90L, r1.quantity(), "Instance 1 should be billed 90 seconds");
        assertEquals(120L, r2.quantity(), "Instance 2 should be billed 120 seconds");
    }

    // ── 8. UsageRecord immutability and append-only storage ──────────────────

    @Test
    void usageRecords_areStoredAppendOnly() {
        String instanceId = "i-abc010";
        long startMs = 11_000_000L;

        meteringService.onLifecycleEvent(event(instanceId, InstanceState.PENDING, InstanceState.RUNNING, startMs));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, startMs + 90_000L));

        // Restart the instance
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.STOPPED, InstanceState.RUNNING, startMs + 200_000L));
        meteringService.onLifecycleEvent(event(instanceId, InstanceState.RUNNING, InstanceState.STOPPING, startMs + 350_000L));

        List<UsageRecord> records = usageRepo.findByInstanceId(instanceId);
        long instanceRecords = records.stream().filter(r -> r.resourceType() == UsageType.INSTANCE_RUNNING).count();

        assertEquals(2, instanceRecords, "Should have 2 INSTANCE_RUNNING records after two run cycles");
    }
}

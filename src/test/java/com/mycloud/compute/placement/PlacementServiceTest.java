package com.mycloud.compute.placement;

import com.mycloud.compute.repository.HostRepository;
import com.mycloud.compute.repository.InMemoryHostRepository;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link PlacementService}.
 * Requirements: 3.1, 3.2, 3.3, 3.4, 3.8, 3.12
 */
class PlacementServiceTest {

    private HostRepository hostRepository;
    private LockManager lockManager;
    private PlacementService spreadService;
    private PlacementService binPackService;

    @BeforeEach
    void setUp() {
        hostRepository = new InMemoryHostRepository();
        lockManager = new LockManager(new InMemoryLockRepository());
        spreadService = new PlacementService(hostRepository, lockManager, new SpreadStrategy());
        binPackService = new PlacementService(hostRepository, lockManager, new BinPackStrategy());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private HostCandidate host(String id, String az, int availVCPUs, long availMemMB) {
        return new HostCandidate(id, az, availVCPUs, availMemMB, 16, 65536L, Map.of());
    }

    private HostCandidate hostWithMeta(String id, String az, int availVCPUs, long availMemMB,
                                       Map<String, String> meta) {
        return new HostCandidate(id, az, availVCPUs, availMemMB, 16, 65536L, meta);
    }

    private PlacementConstraints constraints(String az, int vcpus, long memMB) {
        return new PlacementConstraints(az, null, vcpus, memMB, null, null);
    }

    // ── 1. Successful placement returns a lease ───────────────────────────────

    @Test
    void schedule_returnsLease_whenHostAvailable() throws InsufficientCapacityException {
        hostRepository.save(host("h-1", "us-east-1a", 8, 16384L));

        PlacementLease lease = spreadService.schedule("i-001", constraints("us-east-1a", 4, 8192L), null);

        assertNotNull(lease);
        assertEquals("h-1", lease.hostId());
        assertEquals("i-001", lease.instanceId());
        assertEquals(4, lease.reservedVCPUs());
        assertEquals(8192L, lease.reservedMemoryMB());
        assertFalse(lease.isExpired());
    }

    // ── 2. Filter by AZ ───────────────────────────────────────────────────────

    @Test
    void schedule_filtersOutHostsInWrongAZ() {
        hostRepository.save(host("h-wrong", "us-west-2a", 8, 16384L));

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", constraints("us-east-1a", 4, 8192L), null),
                "Should reject when no host is in the required AZ");
    }

    // ── 3. Filter by vCPU capacity ────────────────────────────────────────────

    @Test
    void schedule_filtersOutHostsWithInsufficientVCPUs() {
        hostRepository.save(host("h-small", "us-east-1a", 2, 16384L));

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", constraints("us-east-1a", 4, 8192L), null),
                "Should reject when no host has enough vCPUs");
    }

    // ── 4. Filter by memory — prevents overcommitment ─────────────────────────

    @Test
    void schedule_filtersOutHostsWithInsufficientMemory() {
        hostRepository.save(host("h-lowmem", "us-east-1a", 8, 4096L));

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", constraints("us-east-1a", 4, 8192L), null),
                "Should reject when no host has enough memory (prevents overcommitment)");
    }

    // ── 5. Filter by tenancy ──────────────────────────────────────────────────

    @Test
    void schedule_filtersOutHostsWithIncompatibleTenancy() {
        hostRepository.save(hostWithMeta("h-shared", "us-east-1a", 8, 16384L,
                Map.of("tenancy", "shared")));

        PlacementConstraints dedicated = new PlacementConstraints(
                "us-east-1a", null, 4, 8192L, null, "dedicated");

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", dedicated, null),
                "Should reject when host tenancy does not match required tenancy");
    }

    // ── 6. Filter by maintenance flag ─────────────────────────────────────────

    @Test
    void schedule_filtersOutHostsUnderMaintenance() {
        hostRepository.save(hostWithMeta("h-maint", "us-east-1a", 8, 16384L,
                Map.of("maintenance", "true")));

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", constraints("us-east-1a", 4, 8192L), null),
                "Should reject hosts flagged as under maintenance");
    }

    // ── 7. InsufficientCapacity when no hosts registered ─────────────────────

    @Test
    void schedule_throwsInsufficientCapacity_whenNoHostsRegistered() {
        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", constraints("us-east-1a", 4, 8192L), null));
    }

    // ── 8. SpreadStrategy picks host with most free capacity ─────────────────

    @Test
    void spreadStrategy_picksHostWithMostFreeCapacity() throws InsufficientCapacityException {
        // h-busy has fewer available vCPUs; h-free has more
        hostRepository.save(host("h-busy", "us-east-1a", 2, 8192L));
        hostRepository.save(host("h-free", "us-east-1a", 8, 16384L));

        PlacementLease lease = spreadService.schedule("i-001", constraints("us-east-1a", 2, 4096L), null);

        assertEquals("h-free", lease.hostId(),
                "SpreadStrategy should prefer the host with the most available vCPUs");
    }

    // ── 9. SpreadStrategy distributes across distinct hosts ───────────────────

    @Test
    void spreadStrategy_distributesAcrossDistinctHosts() throws InsufficientCapacityException {
        hostRepository.save(host("h-1", "us-east-1a", 8, 16384L));
        hostRepository.save(host("h-2", "us-east-1a", 8, 16384L));

        PlacementGroup group = new PlacementGroup("pg-1", "my-spread-group", PlacementGroupType.SPREAD);
        PlacementConstraints c = constraints("us-east-1a", 2, 4096L);

        PlacementLease lease1 = spreadService.schedule("i-001", c, group);
        PlacementLease lease2 = spreadService.schedule("i-002", c, group);

        assertNotEquals(lease1.hostId(), lease2.hostId(),
                "SPREAD group: each instance must land on a distinct host");
    }

    // ── 10. SpreadStrategy rejects when SPREAD group exhausts distinct hosts ──

    @Test
    void spreadStrategy_throwsInsufficientCapacity_whenSpreadGroupExhaustsHosts() throws InsufficientCapacityException {
        hostRepository.save(host("h-only", "us-east-1a", 8, 16384L));

        PlacementGroup group = new PlacementGroup("pg-2", "tight-group", PlacementGroupType.SPREAD);
        PlacementConstraints c = constraints("us-east-1a", 2, 4096L);

        spreadService.schedule("i-001", c, group); // uses h-only

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-002", c, group),
                "SPREAD group: should fail when no distinct host remains");
    }

    // ── 11. BinPackStrategy picks host with least free capacity ──────────────

    @Test
    void binPackStrategy_picksHostWithLeastFreeCapacity() throws InsufficientCapacityException {
        hostRepository.save(host("h-busy", "us-east-1a", 2, 8192L));
        hostRepository.save(host("h-free", "us-east-1a", 8, 16384L));

        PlacementLease lease = binPackService.schedule("i-001", constraints("us-east-1a", 2, 4096L), null);

        assertEquals("h-busy", lease.hostId(),
                "BinPackStrategy should prefer the most-utilised host (fewest available vCPUs)");
    }

    // ── 12. PlacementLease has correct expiry ─────────────────────────────────

    @Test
    void schedule_leaseHasCorrectExpiry() throws InsufficientCapacityException {
        hostRepository.save(host("h-1", "us-east-1a", 8, 16384L));
        long before = System.currentTimeMillis();

        PlacementLease lease = new PlacementService(
                hostRepository, lockManager, new SpreadStrategy(), 5_000L)
                .schedule("i-001", constraints("us-east-1a", 2, 4096L), null);

        long after = System.currentTimeMillis();
        assertTrue(lease.expiresAt() >= before + 5_000L,
                "Lease expiry should be at least leaseDurationMs from now");
        assertTrue(lease.expiresAt() <= after + 5_000L,
                "Lease expiry should not be more than leaseDurationMs + test overhead from now");
        assertFalse(lease.isExpired(), "Freshly issued lease must not be expired");
    }

    // ── 13. release() frees the lock ─────────────────────────────────────────

    @Test
    void release_freesLock_allowingRescheduling() throws InsufficientCapacityException {
        hostRepository.save(host("h-1", "us-east-1a", 8, 16384L));

        PlacementService svc = new PlacementService(
                hostRepository, lockManager, new SpreadStrategy(), 60_000L);

        PlacementLease lease = svc.schedule("i-001", constraints("us-east-1a", 2, 4096L), null);
        svc.release(lease);

        // After release, the same host should be schedulable again for a different instance
        PlacementLease lease2 = svc.schedule("i-002", constraints("us-east-1a", 2, 4096L), null);
        assertEquals("h-1", lease2.hostId(), "Host should be available again after lease release");
    }

    // ── 14. Hardware profile filter ───────────────────────────────────────────

    @Test
    void schedule_filtersOutHostsWithIncompatibleHardwareProfile() {
        hostRepository.save(hostWithMeta("h-general", "us-east-1a", 8, 16384L,
                Map.of("hardwareProfile", "general")));

        PlacementConstraints computeOptimized = new PlacementConstraints(
                "us-east-1a", null, 4, 8192L, "compute", null);

        assertThrows(InsufficientCapacityException.class,
                () -> spreadService.schedule("i-001", computeOptimized, null),
                "Should reject when host hardware profile does not match required profile");
    }
}

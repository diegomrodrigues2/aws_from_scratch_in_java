package com.mycloud.compute.placement;

import com.mycloud.compute.repository.HostRepository;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.LockResult;

import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Selects a host for a new instance using a two-phase filter-then-score approach,
 * then issues a transactional {@link PlacementLease} backed by the {@link LockManager}.
 *
 * <h2>Phase 1 — Filtering (hard constraints)</h2>
 * Eliminates hosts that:
 * <ul>
 *   <li>have insufficient vCPU or memory capacity</li>
 *   <li>are in the wrong Availability Zone</li>
 *   <li>are under maintenance ({@code "maintenance"} metadata key = {@code "true"})</li>
 *   <li>have incompatible tenancy ({@code "tenancy"} metadata key mismatch)</li>
 *   <li>have an incompatible hardware profile</li>
 * </ul>
 *
 * <h2>Phase 2 — Scoring (soft constraints)</h2>
 * Delegates to the configured {@link PlacementStrategy} to rank surviving candidates.
 *
 * <h2>PlacementGroup support</h2>
 * <ul>
 *   <li>SPREAD — each instance in the group must land on a distinct host</li>
 *   <li>CLUSTER — instances must share the same AZ (already enforced by AZ filter)</li>
 * </ul>
 *
 * Requirements: 3.1, 3.2, 3.6, 3.7, 3.8, 3.9, 3.10, 3.11, 3.12
 */
public final class PlacementService {

    private static final String HOLDER_ID = "placement-service";
    private static final long DEFAULT_LEASE_DURATION_MS = 60_000L; // 60 seconds

    private final HostRepository hostRepository;
    private final LockManager lockManager;
    private final PlacementStrategy strategy;
    private final long leaseDurationMs;

    /** Tracks which hosts are already used by a given PlacementGroup (groupId → set of hostIds). */
    private final ConcurrentHashMap<String, Set<String>> placementGroupHosts = new ConcurrentHashMap<>();

    public PlacementService(
            HostRepository hostRepository,
            LockManager lockManager,
            PlacementStrategy strategy) {
        this(hostRepository, lockManager, strategy, DEFAULT_LEASE_DURATION_MS);
    }

    public PlacementService(
            HostRepository hostRepository,
            LockManager lockManager,
            PlacementStrategy strategy,
            long leaseDurationMs) {
        this.hostRepository = Objects.requireNonNull(hostRepository, "hostRepository must not be null");
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
        this.strategy = Objects.requireNonNull(strategy, "strategy must not be null");
        if (leaseDurationMs <= 0) {
            throw new IllegalArgumentException("leaseDurationMs must be positive");
        }
        this.leaseDurationMs = leaseDurationMs;
    }

    /**
     * Selects a host for the given instance and issues a {@link PlacementLease}.
     *
     * @param instanceId  the instance being placed
     * @param constraints hard and soft placement constraints
     * @param group       optional PlacementGroup; may be null
     * @return a confirmed PlacementLease for the selected host
     * @throws InsufficientCapacityException if no host satisfies all hard constraints
     * Requirements: 3.1, 3.2, 3.6, 3.7, 3.8, 3.9, 3.10, 3.11, 3.12
     */
    public PlacementLease schedule(
            String instanceId,
            PlacementConstraints constraints,
            PlacementGroup group) throws InsufficientCapacityException {

        Objects.requireNonNull(instanceId, "instanceId must not be null");
        Objects.requireNonNull(constraints, "constraints must not be null");

        // Phase 1: filter
        List<HostCandidate> candidates = filter(hostRepository.findAll(), constraints, group);

        if (candidates.isEmpty()) {
            throw new InsufficientCapacityException(
                    "No host satisfies placement constraints for instance '" + instanceId
                            + "': requiredVCPUs=" + constraints.requiredVCPUs()
                            + ", requiredMemoryMB=" + constraints.requiredMemoryMB()
                            + ", az=" + constraints.requiredAZ()
                            + ", tenancy=" + constraints.tenancy()
                            + ", hardwareProfile=" + constraints.hardwareProfile());
        }

        // Phase 2: score
        List<HostCandidate> ranked = strategy.score(candidates, constraints);

        // Try each candidate in ranked order until we acquire a lock
        for (HostCandidate host : ranked) {
            String lockKey = "placement:" + host.hostId() + ":" + instanceId;
            LockResult result = lockManager.acquire(lockKey, HOLDER_ID, leaseDurationMs);

            if (result.acquired()) {
                long now = System.currentTimeMillis();
                PlacementLease lease = new PlacementLease(
                        UUID.randomUUID().toString(),
                        host.hostId(),
                        instanceId,
                        constraints.requiredVCPUs(),
                        constraints.requiredMemoryMB(),
                        now + leaseDurationMs,
                        now,
                        lockKey
                );

                // Track PlacementGroup membership for SPREAD enforcement
                if (group != null && group.type() == PlacementGroupType.SPREAD) {
                    placementGroupHosts
                            .computeIfAbsent(group.groupId(), k -> ConcurrentHashMap.newKeySet())
                            .add(host.hostId());
                }

                return lease;
            }
        }

        throw new InsufficientCapacityException(
                "Could not acquire placement lock for instance '" + instanceId
                        + "': all candidate hosts are currently locked.");
    }

    /**
     * Releases the capacity reservation held by the given lease.
     * Should be called on rollback or when the lease is no longer needed.
     *
     * @param lease the lease to release
     * Requirements: 3.7
     */
    public void release(PlacementLease lease) {
        Objects.requireNonNull(lease, "lease must not be null");
        lockManager.release(lease.lockKey(), HOLDER_ID);
    }

    // ── Filtering ─────────────────────────────────────────────────────────────

    /**
     * Applies all hard-constraint filters to the full host list.
     * Requirements: 3.2, 3.9, 3.10, 3.11, 3.12
     */
    private List<HostCandidate> filter(
            List<HostCandidate> all,
            PlacementConstraints constraints,
            PlacementGroup group) {

        Set<String> usedByGroup = group != null && group.type() == PlacementGroupType.SPREAD
                ? placementGroupHosts.getOrDefault(group.groupId(), Set.of())
                : Set.of();

        return all.stream()
                .filter(h -> hasEnoughCapacity(h, constraints))
                .filter(h -> matchesAZ(h, constraints))
                .filter(h -> !isUnderMaintenance(h))
                .filter(h -> matchesTenancy(h, constraints))
                .filter(h -> matchesHardwareProfile(h, constraints))
                .filter(h -> !usedByGroup.contains(h.hostId()))
                .collect(Collectors.toList());
    }

    /** Hard constraint: vCPU and memory must fit without overcommitting memory. Requirements: 3.2, 3.12 */
    private boolean hasEnoughCapacity(HostCandidate host, PlacementConstraints constraints) {
        return host.availableVCPUs() >= constraints.requiredVCPUs()
                && host.availableMemoryMB() >= constraints.requiredMemoryMB();
    }

    /** Hard constraint: AZ must match when specified. Requirements: 3.2 */
    private boolean matchesAZ(HostCandidate host, PlacementConstraints constraints) {
        String requiredAZ = constraints.requiredAZ();
        return requiredAZ == null || requiredAZ.isEmpty()
                || requiredAZ.equals(host.availabilityZone());
    }

    /** Hard constraint: hosts flagged as under maintenance are excluded. Requirements: 3.2 */
    private boolean isUnderMaintenance(HostCandidate host) {
        return "true".equalsIgnoreCase(host.metadata().get("maintenance"));
    }

    /** Hard constraint: tenancy must match when specified. Requirements: 3.2, 3.11 */
    private boolean matchesTenancy(HostCandidate host, PlacementConstraints constraints) {
        String requiredTenancy = constraints.tenancy();
        if (requiredTenancy == null || requiredTenancy.isEmpty()) {
            return true;
        }
        String hostTenancy = host.metadata().getOrDefault("tenancy", "default");
        return requiredTenancy.equals(hostTenancy);
    }

    /** Hard constraint: hardware profile must match when specified. Requirements: 3.2 */
    private boolean matchesHardwareProfile(HostCandidate host, PlacementConstraints constraints) {
        String requiredProfile = constraints.hardwareProfile();
        if (requiredProfile == null || requiredProfile.isEmpty()) {
            return true;
        }
        String hostProfile = host.metadata().getOrDefault("hardwareProfile", "general");
        return requiredProfile.equals(hostProfile);
    }
}

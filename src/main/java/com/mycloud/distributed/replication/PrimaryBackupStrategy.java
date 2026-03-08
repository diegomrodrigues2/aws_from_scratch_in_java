package com.mycloud.distributed.replication;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Primary-Backup replication strategy (Req 11.2, 11.5).
 *
 * <p>The primary node processes the write synchronously. Backup nodes receive the data
 * asynchronously. If the primary fails, a new primary is elected from the available backups
 * (the first healthy backup becomes the new primary).
 *
 * <p>Primary election is performed lazily: if the designated primary node fails to write,
 * the strategy promotes the first available backup and retries the write on the new primary.
 */
public class PrimaryBackupStrategy implements ReplicationStrategy {

    private final ExecutorService asyncExecutor;

    public PrimaryBackupStrategy() {
        this.asyncExecutor = Executors.newCachedThreadPool();
    }

    /** Constructor for testing — allows injecting a custom executor. */
    PrimaryBackupStrategy(ExecutorService asyncExecutor) {
        this.asyncExecutor = asyncExecutor;
    }

    @Override
    public WriteResult replicate(byte[] data, List<ReplicaNode> replicas)
            throws ReplicationException {

        if (replicas == null || replicas.isEmpty()) {
            throw new ReplicationException("No replicas available for primary-backup replication");
        }

        List<ReplicaNode> mutableReplicas = new ArrayList<>(replicas);
        ReplicaNode primary = findPrimary(mutableReplicas);

        if (primary == null) {
            throw new ReplicationException("No primary node found and no backups available for election");
        }

        boolean primarySuccess = primary.write(data);

        if (!primarySuccess) {
            // Primary failed — elect a new primary from backups (Req 11.5)
            primary = electNewPrimary(mutableReplicas, primary);
            if (primary == null) {
                throw new ReplicationException("Primary failed and no backup available for election");
            }
            primarySuccess = primary.write(data);
            if (!primarySuccess) {
                throw new ReplicationException("Newly elected primary also failed to write");
            }
        }

        replicateToBackupsAsync(data, mutableReplicas, primary);

        return new WriteResult(true, 1, 1);
    }

    /**
     * Finds the first node marked as primary, or {@code null} if none exists.
     */
    private ReplicaNode findPrimary(List<ReplicaNode> replicas) {
        return replicas.stream()
                .filter(ReplicaNode::isPrimary)
                .findFirst()
                .orElse(null);
    }

    /**
     * Elects a new primary from the backup nodes (Req 11.5).
     * The first backup that is not the failed primary is promoted.
     *
     * @param replicas      the full replica list (mutated in-place to reflect new primary)
     * @param failedPrimary the node that failed
     * @return the newly elected primary, or {@code null} if no backup is available
     */
    private ReplicaNode electNewPrimary(List<ReplicaNode> replicas, ReplicaNode failedPrimary) {
        for (int i = 0; i < replicas.size(); i++) {
            ReplicaNode candidate = replicas.get(i);
            if (!candidate.getNodeId().equals(failedPrimary.getNodeId())) {
                ReplicaNode newPrimary = candidate.withPrimary(true);
                replicas.set(i, newPrimary);
                // Demote the failed primary
                demoteFailedPrimary(replicas, failedPrimary);
                return newPrimary;
            }
        }
        return null;
    }

    private void demoteFailedPrimary(List<ReplicaNode> replicas, ReplicaNode failedPrimary) {
        for (int i = 0; i < replicas.size(); i++) {
            if (replicas.get(i).getNodeId().equals(failedPrimary.getNodeId())) {
                replicas.set(i, failedPrimary.withPrimary(false));
                return;
            }
        }
    }

    /**
     * Sends data to all backup nodes asynchronously (fire-and-forget).
     */
    private void replicateToBackupsAsync(byte[] data, List<ReplicaNode> replicas,
                                          ReplicaNode primary) {
        for (ReplicaNode replica : replicas) {
            if (!replica.getNodeId().equals(primary.getNodeId())) {
                asyncExecutor.submit(() -> {
                    try {
                        replica.write(data);
                    } catch (Exception ignored) {
                        // Async backup failures are tolerated
                    }
                });
            }
        }
    }

    /** Shuts down the internal async executor. Call when the strategy is no longer needed. */
    public void shutdown() {
        asyncExecutor.shutdownNow();
    }
}

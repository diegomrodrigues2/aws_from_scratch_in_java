package com.mycloud.distributed.replication;

import java.util.List;

/**
 * Strategy interface for replication algorithms (Strategy Pattern — Req 11.6, 14.1).
 *
 * <p>Implementations define how data is replicated across a set of {@link ReplicaNode}s.
 * The {@link ReplicationManager} delegates to the active strategy, allowing the algorithm
 * to be swapped at configuration time without changing consumer code.
 */
public interface ReplicationStrategy {

    /**
     * Replicates {@code data} to the given {@code replicas}.
     *
     * @param data     the bytes to replicate
     * @param replicas the list of replica nodes to write to
     * @return a {@link WriteResult} describing the outcome
     * @throws ReplicationException if the strategy cannot satisfy its durability guarantee
     */
    WriteResult replicate(byte[] data, List<ReplicaNode> replicas) throws ReplicationException;
}

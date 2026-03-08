package com.mycloud.distributed.replication;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Manages data replication across a group of replica nodes using a configurable strategy
 * (Strategy Pattern — Req 11.6, 14.1).
 *
 * <p>The active {@link ReplicationStrategy} can be swapped at any time via
 * {@link #setStrategy(ReplicationStrategy)} without changing consumer code.
 *
 * <p>Usage:
 * <pre>{@code
 * List<ReplicaNode> nodes = List.of(
 *     new ReplicaNode("n1", "host1", 8001, true),
 *     new ReplicaNode("n2", "host2", 8002, false),
 *     new ReplicaNode("n3", "host3", 8003, false)
 * );
 * ReplicationManager manager = new ReplicationManager(new QuorumStrategy(500), nodes);
 * WriteResult result = manager.write("hello".getBytes());
 * }</pre>
 */
public class ReplicationManager {

    private ReplicationStrategy strategy;
    private final List<ReplicaNode> replicas;

    /**
     * @param strategy initial replication strategy
     * @param replicas the replica nodes to replicate data to
     */
    public ReplicationManager(ReplicationStrategy strategy, List<ReplicaNode> replicas) {
        Objects.requireNonNull(strategy, "strategy must not be null");
        Objects.requireNonNull(replicas, "replicas must not be null");
        if (replicas.isEmpty()) {
            throw new IllegalArgumentException("replicas must not be empty");
        }
        this.strategy = strategy;
        this.replicas = new ArrayList<>(replicas);
    }

    /**
     * Swaps the active replication strategy (Req 11.6, 14.1).
     *
     * @param strategy the new strategy to use for subsequent writes
     */
    public void setStrategy(ReplicationStrategy strategy) {
        Objects.requireNonNull(strategy, "strategy must not be null");
        this.strategy = strategy;
    }

    /**
     * Writes {@code data} to the replica group using the active strategy.
     *
     * @param data the bytes to replicate
     * @return a {@link WriteResult} describing the outcome
     * @throws ReplicationException if the strategy's durability guarantee cannot be met
     */
    public WriteResult write(byte[] data) throws ReplicationException {
        Objects.requireNonNull(data, "data must not be null");
        return strategy.replicate(data, replicas);
    }

    /** Returns an unmodifiable view of the current replica list. */
    public List<ReplicaNode> getReplicas() {
        return List.copyOf(replicas);
    }

    /** Returns the currently active strategy. */
    public ReplicationStrategy getStrategy() {
        return strategy;
    }
}

package com.mycloud.distributed.replication;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Quorum replication strategy (Req 11.1, 11.3, 11.4).
 *
 * <p>A write is confirmed when at least ⌊N/2⌋ + 1 replicas acknowledge it within
 * the configured timeout. All replicas are contacted concurrently; the strategy
 * returns as soon as quorum is reached or the timeout expires.
 */
public class QuorumStrategy implements ReplicationStrategy {

    private final long timeoutMs;

    /**
     * @param timeoutMs maximum time to wait for quorum confirmations (milliseconds)
     */
    public QuorumStrategy(long timeoutMs) {
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("timeoutMs must be positive");
        }
        this.timeoutMs = timeoutMs;
    }

    @Override
    public WriteResult replicate(byte[] data, List<ReplicaNode> replicas)
            throws ReplicationException {

        if (replicas == null || replicas.isEmpty()) {
            throw new ReplicationException("No replicas available for quorum replication");
        }

        int totalReplicas = replicas.size();
        int quorum = (totalReplicas / 2) + 1;

        AtomicInteger confirmations = new AtomicInteger(0);
        CountDownLatch quorumReached = new CountDownLatch(quorum);

        ExecutorService executor = Executors.newFixedThreadPool(totalReplicas);
        try {
            submitWriteTasks(data, replicas, confirmations, quorumReached, executor);
            boolean reached = quorumReached.await(timeoutMs, TimeUnit.MILLISECONDS);

            int confirmed = confirmations.get();
            if (!reached || confirmed < quorum) {
                throw new ReplicationException(
                        "Quorum not reached: got " + confirmed + "/" + totalReplicas
                        + " confirmations, required " + quorum
                        + " within " + timeoutMs + "ms");
            }
            return new WriteResult(true, confirmed, quorum);

        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new ReplicationException("Quorum replication interrupted", e);
        } finally {
            executor.shutdownNow();
        }
    }

    private void submitWriteTasks(byte[] data, List<ReplicaNode> replicas,
                                  AtomicInteger confirmations,
                                  CountDownLatch quorumReached,
                                  ExecutorService executor) {
        for (ReplicaNode replica : replicas) {
            executor.submit(() -> {
                try {
                    boolean success = replica.write(data);
                    if (success) {
                        confirmations.incrementAndGet();
                        quorumReached.countDown();
                    }
                } catch (Exception ignored) {
                    // Individual replica failure — quorum may still be reachable
                }
            });
        }
    }

    public long getTimeoutMs() {
        return timeoutMs;
    }
}

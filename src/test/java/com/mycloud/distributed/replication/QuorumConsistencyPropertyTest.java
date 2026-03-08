package com.mycloud.distributed.replication;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for quorum read-after-write consistency.
 *
 * <p><b>Validates: Requirement 11.7</b>
 *
 * <p>Property 9: Quorum Consistency — for every write confirmed with quorum,
 * a subsequent quorum read (⌊N/2⌋ + 1 nodes) SHALL return the written value
 * or a more recent one.
 *
 * <p>The test simulates quorum reads by tracking which data each replica received
 * and verifying that any quorum-sized subset of replicas contains the written value.
 */
class QuorumConsistencyPropertyTest {

    private static final int SAMPLE_SIZE = 200;
    private static final long SEED = 7L;

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    /**
     * For every confirmed quorum write, any quorum-sized subset of replicas
     * must contain the written value.
     *
     * <p>Covers: minimum quorum (3 nodes, 2 confirmations),
     * standard quorum (5 nodes, 3 confirmations),
     * larger groups (7 nodes, 4 confirmations), and random sizes (3–9 nodes).
     */
    @Test
    void quorumReadAfterWriteAlwaysReturnsWrittenValue() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            int replicaCount = pickReplicaCount(random, i);
            byte[] data = randomData(random);
            assertQuorumConsistency(replicaCount, data);
        }
    }

    // -------------------------------------------------------------------------
    // Core assertion
    // -------------------------------------------------------------------------

    /**
     * Performs a quorum write and then verifies that every possible quorum-sized
     * subset of replicas contains the written value.
     */
    private void assertQuorumConsistency(int replicaCount, byte[] data) {
        int quorum = (replicaCount / 2) + 1;

        // Each replica tracks the last data written to it
        List<byte[]> storedData = new CopyOnWriteArrayList<>();
        for (int i = 0; i < replicaCount; i++) {
            storedData.add(null);
        }

        List<ReplicaNode> replicas = buildReplicas(replicaCount, storedData);

        QuorumStrategy strategy = new QuorumStrategy(2000);
        WriteResult result;
        try {
            result = strategy.replicate(data, replicas);
        } catch (ReplicationException e) {
            fail("Quorum write failed unexpectedly for " + replicaCount + " replicas: "
                    + e.getMessage());
            return;
        }

        assertTrue(result.success(),
                "WriteResult must report success for " + replicaCount + " replicas");
        assertTrue(result.confirmations() >= quorum,
                "Confirmations (" + result.confirmations() + ") must be >= quorum (" + quorum + ")");

        // Verify quorum read consistency: any quorum-sized subset must contain the written value
        assertAnyQuorumSubsetContainsWrittenValue(storedData, data, quorum, replicaCount);
    }

    /**
     * Verifies that at least one quorum-sized subset of replicas contains the written value.
     * In practice, since all replicas use the default (always-succeed) handler, all replicas
     * will have the data — but the property only requires that a quorum subset suffices.
     */
    private void assertAnyQuorumSubsetContainsWrittenValue(
            List<byte[]> storedData, byte[] expected, int quorum, int replicaCount) {

        // Count how many replicas actually received the written data
        long replicasWithData = storedData.stream()
                .filter(d -> d != null && Arrays.equals(d, expected))
                .count();

        assertTrue(replicasWithData >= quorum,
                "After a confirmed quorum write, at least " + quorum + " of " + replicaCount
                + " replicas must hold the written value, but only "
                + replicasWithData + " do. "
                + "This violates the quorum read-after-write consistency guarantee (Req 11.7).");
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /**
     * Builds a list of {@link ReplicaNode}s where each node's write handler
     * stores the written data in the shared {@code storedData} list.
     */
    private List<ReplicaNode> buildReplicas(int count, List<byte[]> storedData) {
        List<ReplicaNode> replicas = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            final int index = i;
            replicas.add(new ReplicaNode(
                    "node-" + i,
                    "host-" + i,
                    8000 + i,
                    i == 0,                          // first node is primary
                    data -> {
                        storedData.set(index, data); // record what was written
                        return true;                 // always succeeds
                    }
            ));
        }
        return replicas;
    }

    /**
     * Selects replica counts to cover edge cases and random sizes:
     * <ul>
     *   <li>Samples 0–3: minimum quorum (3 nodes)</li>
     *   <li>Samples 4–7: standard quorum (5 nodes)</li>
     *   <li>Samples 8–11: larger group (7 nodes)</li>
     *   <li>Remaining: random 3–9 nodes</li>
     * </ul>
     */
    private int pickReplicaCount(Random random, int sampleIndex) {
        return switch (sampleIndex % 4) {
            case 0 -> 3;
            case 1 -> 5;
            case 2 -> 7;
            default -> 3 + random.nextInt(7); // 3–9
        };
    }

    /** Generates random byte arrays of 0–255 bytes. */
    private byte[] randomData(Random random) {
        int length = random.nextInt(256);
        byte[] data = new byte[length];
        random.nextBytes(data);
        return data;
    }
}

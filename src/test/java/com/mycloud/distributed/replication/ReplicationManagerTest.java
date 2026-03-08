package com.mycloud.distributed.replication;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link ReplicationManager} covering all replication scenarios.
 *
 * <p>Requirements: 11.1, 11.2, 11.3, 11.4, 11.5, 11.6
 */
class ReplicationManagerTest {

    private static final byte[] DATA = "hello".getBytes();

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    /** Creates a node that always succeeds. */
    private ReplicaNode successNode(String id, boolean primary) {
        return new ReplicaNode(id, "localhost", 8000 + Integer.parseInt(id.replaceAll("\\D", "")),
                primary, data -> true);
    }

    /** Creates a node that always fails. */
    private ReplicaNode failingNode(String id, boolean primary) {
        return new ReplicaNode(id, "localhost", 9000 + Integer.parseInt(id.replaceAll("\\D", "")),
                primary, data -> false);
    }

    // =========================================================================
    // Quorum — escrita com quorum atingido (Req 11.1, 11.3)
    // =========================================================================

    @Test
    void quorum_writeSucceeds_whenMajorityConfirms() throws ReplicationException {
        // 3 nodes → quorum = 2; all succeed
        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                successNode("2", false),
                successNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(500), replicas);

        WriteResult result = manager.write(DATA);

        assertTrue(result.success());
        assertTrue(result.confirmations() >= result.required(),
                "confirmations must be >= required quorum");
        assertEquals(2, result.required()); // ⌊3/2⌋ + 1 = 2
    }

    @Test
    void quorum_writeSucceeds_withExactlyQuorumConfirmations() throws ReplicationException {
        // 5 nodes → quorum = 3; only 3 succeed (2 fail)
        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                successNode("2", false),
                successNode("3", false),
                failingNode("4", false),
                failingNode("5", false)
        );
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(500), replicas);

        WriteResult result = manager.write(DATA);

        assertTrue(result.success());
        assertEquals(3, result.required()); // ⌊5/2⌋ + 1 = 3
        assertTrue(result.confirmations() >= 3);
    }

    // =========================================================================
    // Quorum — escrita com quorum não atingido dentro do timeout (Req 11.4)
    // =========================================================================

    @Test
    void quorum_throwsReplicationException_whenQuorumNotReachedWithinTimeout() {
        // 3 nodes → quorum = 2; only 1 succeeds
        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                failingNode("2", false),
                failingNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(200), replicas);

        ReplicationException ex = assertThrows(ReplicationException.class,
                () -> manager.write(DATA));

        assertTrue(ex.getMessage().contains("Quorum not reached"),
                "Exception message should describe quorum failure");
    }

    @Test
    void quorum_throwsReplicationException_whenAllNodesFail() {
        List<ReplicaNode> replicas = List.of(
                failingNode("1", true),
                failingNode("2", false),
                failingNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(200), replicas);

        assertThrows(ReplicationException.class, () -> manager.write(DATA));
    }

    @Test
    void quorum_throwsReplicationException_whenNodesAreSlowerThanTimeout() {
        // Nodes that block longer than the timeout
        List<ReplicaNode> replicas = List.of(
                new ReplicaNode("1", "localhost", 8001, true, data -> {
                    try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return true;
                }),
                new ReplicaNode("2", "localhost", 8002, false, data -> {
                    try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return true;
                }),
                new ReplicaNode("3", "localhost", 8003, false, data -> {
                    try { Thread.sleep(500); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                    return true;
                })
        );
        // Timeout shorter than node response time
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(50), replicas);

        assertThrows(ReplicationException.class, () -> manager.write(DATA));
    }

    // =========================================================================
    // PrimaryBackup — replicação assíncrona (Req 11.2)
    // =========================================================================

    @Test
    void primaryBackup_writeSucceeds_primaryProcessesSynchronously() throws ReplicationException {
        AtomicInteger primaryWrites = new AtomicInteger(0);

        List<ReplicaNode> replicas = List.of(
                new ReplicaNode("1", "localhost", 8001, true, data -> {
                    primaryWrites.incrementAndGet();
                    return true;
                }),
                successNode("2", false),
                successNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        WriteResult result = manager.write(DATA);

        assertTrue(result.success());
        assertEquals(1, primaryWrites.get(), "Primary must write synchronously before returning");
    }

    @Test
    void primaryBackup_backupsReceiveDataAsynchronously() throws Exception {
        CountDownLatch backupsWritten = new CountDownLatch(2);

        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                new ReplicaNode("2", "localhost", 8002, false, data -> {
                    backupsWritten.countDown();
                    return true;
                }),
                new ReplicaNode("3", "localhost", 8003, false, data -> {
                    backupsWritten.countDown();
                    return true;
                })
        );
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        WriteResult result = manager.write(DATA);

        assertTrue(result.success());
        // Backups are async — wait for them to complete
        assertTrue(backupsWritten.await(2, TimeUnit.SECONDS),
                "Both backup nodes should receive data asynchronously");
    }

    @Test
    void primaryBackup_writeSucceeds_withSinglePrimaryNode() throws ReplicationException {
        List<ReplicaNode> replicas = List.of(successNode("1", true));
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        WriteResult result = manager.write(DATA);

        assertTrue(result.success());
    }

    // =========================================================================
    // PrimaryBackup — eleição de novo primário (Req 11.5)
    // =========================================================================

    @Test
    void primaryBackup_electsNewPrimary_whenOriginalPrimaryFails() throws ReplicationException {
        AtomicInteger backupWrites = new AtomicInteger(0);

        List<ReplicaNode> replicas = List.of(
                failingNode("1", true),                          // primary fails
                new ReplicaNode("2", "localhost", 8002, false, data -> {
                    backupWrites.incrementAndGet();
                    return true;                                  // backup becomes new primary
                }),
                successNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        WriteResult result = manager.write(DATA);

        assertTrue(result.success(), "Write should succeed after electing a new primary");
        assertTrue(backupWrites.get() >= 1, "New primary (backup) must have written the data");
    }

    @Test
    void primaryBackup_throwsReplicationException_whenAllNodesFail() {
        List<ReplicaNode> replicas = List.of(
                failingNode("1", true),
                failingNode("2", false),
                failingNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        assertThrows(ReplicationException.class, () -> manager.write(DATA));
    }

    @Test
    void primaryBackup_throwsReplicationException_whenNoPrimaryAndNoBackupAvailable() {
        // Only one node and it fails — no backup to elect
        List<ReplicaNode> replicas = List.of(failingNode("1", true));
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        assertThrows(ReplicationException.class, () -> manager.write(DATA));
    }

    // =========================================================================
    // setStrategy — troca de estratégia em tempo de configuração (Req 11.6, 14.1)
    // =========================================================================

    @Test
    void setStrategy_switchesFromQuorumToPrimaryBackup() throws ReplicationException {
        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                successNode("2", false),
                successNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(500), replicas);

        // Initial strategy is Quorum
        assertInstanceOf(QuorumStrategy.class, manager.getStrategy());

        // Switch to PrimaryBackup
        manager.setStrategy(new PrimaryBackupStrategy());
        assertInstanceOf(PrimaryBackupStrategy.class, manager.getStrategy());

        // Write should succeed with the new strategy
        WriteResult result = manager.write(DATA);
        assertTrue(result.success());
    }

    @Test
    void setStrategy_switchesFromPrimaryBackupToQuorum() throws ReplicationException {
        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                successNode("2", false),
                successNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new PrimaryBackupStrategy(), replicas);

        manager.setStrategy(new QuorumStrategy(500));
        assertInstanceOf(QuorumStrategy.class, manager.getStrategy());

        WriteResult result = manager.write(DATA);
        assertTrue(result.success());
    }

    @Test
    void setStrategy_throwsNullPointerException_whenStrategyIsNull() {
        List<ReplicaNode> replicas = List.of(successNode("1", true));
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(500), replicas);

        assertThrows(NullPointerException.class, () -> manager.setStrategy(null));
    }

    @Test
    void setStrategy_newStrategyIsUsedForSubsequentWrites() throws ReplicationException {
        // Start with a strategy that will fail (quorum not reachable)
        List<ReplicaNode> replicas = List.of(
                successNode("1", true),
                failingNode("2", false),
                failingNode("3", false)
        );
        ReplicationManager manager = new ReplicationManager(new QuorumStrategy(200), replicas);

        // Quorum fails with only 1 of 3 succeeding
        assertThrows(ReplicationException.class, () -> manager.write(DATA));

        // Switch to PrimaryBackup — should succeed since primary (node 1) works
        manager.setStrategy(new PrimaryBackupStrategy());
        WriteResult result = manager.write(DATA);
        assertTrue(result.success());
    }

    // =========================================================================
    // ReplicationManager construction guards
    // =========================================================================

    @Test
    void constructor_throwsNullPointerException_whenStrategyIsNull() {
        List<ReplicaNode> replicas = List.of(successNode("1", true));
        assertThrows(NullPointerException.class,
                () -> new ReplicationManager(null, replicas));
    }

    @Test
    void constructor_throwsNullPointerException_whenReplicasIsNull() {
        assertThrows(NullPointerException.class,
                () -> new ReplicationManager(new QuorumStrategy(500), null));
    }

    @Test
    void constructor_throwsIllegalArgumentException_whenReplicasIsEmpty() {
        assertThrows(IllegalArgumentException.class,
                () -> new ReplicationManager(new QuorumStrategy(500), List.of()));
    }
}

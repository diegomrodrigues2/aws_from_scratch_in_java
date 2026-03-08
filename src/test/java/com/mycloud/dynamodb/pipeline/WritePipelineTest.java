package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.exception.TransientWriteFailureException;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.FailureMode;
import com.mycloud.dynamodb.storage.MockStorageNodeAdapter;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link WritePipeline}.
 *
 * <p>Validates Requirements 4.1, 4.2, 4.5, 4.7.
 */
class WritePipelineTest {

    private WritePipeline pipeline;

    @BeforeEach
    void setUp() {
        pipeline = new WritePipeline();
    }

    // -------------------------------------------------------------------------
    // Helper factories
    // -------------------------------------------------------------------------

    private MockStorageNodeAdapter healthyReplica(String id) {
        return new MockStorageNodeAdapter(id, "az-1");
    }

    private MockStorageNodeAdapter crashingReplica(String id) {
        MockStorageNodeAdapter adapter = new MockStorageNodeAdapter(id, "az-2");
        adapter.setFailureMode(FailureMode.CRASH);
        return adapter;
    }

    private PartitionContext context(String partitionId, List<StorageNodeAdapter> replicas) {
        return new PartitionContext(partitionId, "rg-1", "leader-1", replicas);
    }

    private PutItemCommand putCommand(String partitionId, String pk, String sk) {
        Map<String, AttributeValue> item = Map.of(
                "pk", new AttributeValue(AttributeType.STRING, pk),
                "data", new AttributeValue(AttributeType.STRING, "value")
        );
        return new PutItemCommand(partitionId, pk, sk, item, System.currentTimeMillis());
    }

    // -------------------------------------------------------------------------
    // Test 1: all 3 healthy replicas — quorum commit succeeds
    // -------------------------------------------------------------------------

    @Test
    void execute_succeedsWithQuorum_2of3Replicas() {
        MockStorageNodeAdapter r1 = healthyReplica("r1");
        MockStorageNodeAdapter r2 = healthyReplica("r2");
        MockStorageNodeAdapter r3 = healthyReplica("r3");
        List<StorageNodeAdapter> replicas = List.of(r1, r2, r3);

        WriteResult result = pipeline.execute(putCommand("p1", "user#1", null), context("p1", replicas));

        assertTrue(result.isSuccess());
        assertEquals(3, result.getCommittedReplicas());
    }

    // -------------------------------------------------------------------------
    // Test 2: 1 crashing replica — 2 ACKs still satisfy quorum
    // -------------------------------------------------------------------------

    @Test
    void execute_succeedsWithMinimumQuorum_2of3() {
        MockStorageNodeAdapter r1 = healthyReplica("r1");
        MockStorageNodeAdapter r2 = healthyReplica("r2");
        MockStorageNodeAdapter r3 = crashingReplica("r3");
        List<StorageNodeAdapter> replicas = List.of(r1, r2, r3);

        WriteResult result = pipeline.execute(putCommand("p1", "user#1", null), context("p1", replicas));

        assertTrue(result.isSuccess());
        assertEquals(2, result.getCommittedReplicas());
    }

    // -------------------------------------------------------------------------
    // Test 3: 2 crashing replicas — only 1 ACK, quorum not reached
    // -------------------------------------------------------------------------

    @Test
    void execute_throwsTransientWriteFailureException_whenQuorumNotReached() {
        MockStorageNodeAdapter r1 = healthyReplica("r1");
        MockStorageNodeAdapter r2 = crashingReplica("r2");
        MockStorageNodeAdapter r3 = crashingReplica("r3");
        List<StorageNodeAdapter> replicas = List.of(r1, r2, r3);

        assertThrows(TransientWriteFailureException.class,
                () -> pipeline.execute(putCommand("p1", "user#1", null), context("p1", replicas)));
    }

    // -------------------------------------------------------------------------
    // Test 4: LSN is monotonically increasing within a partition
    // -------------------------------------------------------------------------

    @Test
    void execute_lsnIsMonotonicallyIncreasing() {
        List<StorageNodeAdapter> replicas = List.of(healthyReplica("r1"), healthyReplica("r2"), healthyReplica("r3"));
        PartitionContext ctx = context("p-lsn", replicas);

        WriteResult r1 = pipeline.execute(putCommand("p-lsn", "k1", null), ctx);
        WriteResult r2 = pipeline.execute(putCommand("p-lsn", "k2", null), ctx);
        WriteResult r3 = pipeline.execute(putCommand("p-lsn", "k3", null), ctx);

        assertEquals(1L, r1.getLsn());
        assertEquals(2L, r2.getLsn());
        assertEquals(3L, r3.getLsn());
    }

    // -------------------------------------------------------------------------
    // Test 5: LSN counters are independent per partition
    // -------------------------------------------------------------------------

    @Test
    void execute_lsnIsIndependentPerPartition() {
        List<StorageNodeAdapter> replicasA = List.of(healthyReplica("a1"), healthyReplica("a2"), healthyReplica("a3"));
        List<StorageNodeAdapter> replicasB = List.of(healthyReplica("b1"), healthyReplica("b2"), healthyReplica("b3"));

        WriteResult resultA = pipeline.execute(putCommand("partition-A", "k1", null), context("partition-A", replicasA));
        WriteResult resultB = pipeline.execute(putCommand("partition-B", "k1", null), context("partition-B", replicasB));

        assertEquals(1L, resultA.getLsn(), "partition-A should start at LSN 1");
        assertEquals(1L, resultB.getLsn(), "partition-B should start at LSN 1 independently");
    }

    // -------------------------------------------------------------------------
    // Test 6: command is applied to the leader (first replica) after quorum
    // -------------------------------------------------------------------------

    @Test
    void execute_appliesCommandToLeaderAfterQuorum() {
        MockStorageNodeAdapter leader = healthyReplica("leader");
        MockStorageNodeAdapter follower1 = healthyReplica("f1");
        MockStorageNodeAdapter follower2 = healthyReplica("f2");
        List<StorageNodeAdapter> replicas = List.of(leader, follower1, follower2);

        pipeline.execute(putCommand("p1", "user#42", "sort#1"), context("p1", replicas));

        assertNotNull(leader.getItem("user#42", "sort#1"), "item must be stored in the leader's B-Tree");
    }

    // -------------------------------------------------------------------------
    // Test 7: WAL entry is persisted on all healthy replicas
    // -------------------------------------------------------------------------

    @Test
    void execute_walEntryPersistedOnAllHealthyReplicas() {
        MockStorageNodeAdapter r1 = healthyReplica("r1");
        MockStorageNodeAdapter r2 = healthyReplica("r2");
        MockStorageNodeAdapter r3 = healthyReplica("r3");
        List<StorageNodeAdapter> replicas = List.of(r1, r2, r3);

        pipeline.execute(putCommand("p1", "user#1", null), context("p1", replicas));

        WALEntry e1 = r1.readWAL(1L);
        WALEntry e2 = r2.readWAL(1L);
        WALEntry e3 = r3.readWAL(1L);

        assertNotNull(e1, "r1 must have WAL entry at LSN 1");
        assertNotNull(e2, "r2 must have WAL entry at LSN 1");
        assertNotNull(e3, "r3 must have WAL entry at LSN 1");
        assertEquals(1L, e1.getLsn());
        assertEquals(1L, e2.getLsn());
        assertEquals(1L, e3.getLsn());
    }

    // -------------------------------------------------------------------------
    // Test 8: CDC consumer is notified after successful commit
    // -------------------------------------------------------------------------

    @Test
    void execute_notifiesCDCConsumer_afterSuccessfulCommit() {
        List<StorageNodeAdapter> replicas = List.of(healthyReplica("r1"), healthyReplica("r2"), healthyReplica("r3"));
        PartitionContext ctx = context("p1", replicas);

        AtomicReference<WALEntry> capturedEntry = new AtomicReference<>();
        AtomicReference<PartitionContext> capturedContext = new AtomicReference<>();

        pipeline.registerCDCConsumer((entry, context) -> {
            capturedEntry.set(entry);
            capturedContext.set(context);
        });

        pipeline.execute(putCommand("p1", "user#1", null), ctx);

        assertNotNull(capturedEntry.get(), "CDC consumer must be called after commit");
        assertEquals(1L, capturedEntry.get().getLsn());
        assertSame(ctx, capturedContext.get());
    }

    // -------------------------------------------------------------------------
    // Test 9: CDC consumer is NOT notified when quorum fails
    // -------------------------------------------------------------------------

    @Test
    void execute_doesNotNotifyCDCConsumer_onQuorumFailure() {
        List<StorageNodeAdapter> replicas = List.of(
                healthyReplica("r1"),
                crashingReplica("r2"),
                crashingReplica("r3")
        );
        PartitionContext ctx = context("p1", replicas);

        List<WALEntry> notified = new ArrayList<>();
        pipeline.registerCDCConsumer((entry, context) -> notified.add(entry));

        assertThrows(TransientWriteFailureException.class,
                () -> pipeline.execute(putCommand("p1", "user#1", null), ctx));

        assertTrue(notified.isEmpty(), "CDC consumer must NOT be called when quorum is not reached");
    }
}

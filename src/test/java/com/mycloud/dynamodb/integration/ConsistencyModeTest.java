package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.api.GetItemResult;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.TableStatus;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestInstance;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Consistency mode integration tests: strong (ConsistentRead=true) and eventual
 * (ConsistentRead=false) read semantics.
 *
 * <p>Validates the full stack end-to-end:
 * Java Control Plane → GAC → MetadataService → ReadPipeline
 * → GrpcStorageNodeAdapter → C++ StorageNode running as a finch container.
 *
 * <p>Validates: Requirements 5.1, 5.2, 5.3, 5.4, 5.5, 5.6
 */
@TestInstance(TestInstance.Lifecycle.PER_CLASS)
class ConsistencyModeTest extends BasePropertyTest {

    private static final String ACCOUNT = "test-account";
    private static final String REGION  = "us-east-1";

    /** Shared simple table reused across property test tries. */
    private volatile String propTable;

    /** Per-try counter for unique partition keys in property tests. */
    private final AtomicInteger tryCounter = new AtomicInteger(0);

    @AfterAll
    void tearDownCluster() { cluster.teardown(); }

    /**
     * Lazily initialises the cluster and shared property-test table before each jqwik try.
     * jqwik does not trigger JUnit 5 @BeforeAll, so we guard here.
     * Also renews the leader lease so it doesn't expire during long property runs.
     */
    @Override
    void beforeEachTry() {
        if (client == null) {
            cluster = new TestClusterManager();
            cluster.startCluster(3);
            client = cluster.client();
        }
        if (propTable == null) {
            propTable = createSimpleTable("consistency-prop");
        }
        // Renew the leader lease before each try — the default lease is 10s and
        // property tests can run for much longer than that.
        cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0")
                .ifPresent(leaderId ->
                        cluster.context().leaderElectionService().renewLease("rg-0", leaderId));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Creates a simple table (partition key only) and waits for ACTIVE. */
    private String createSimpleTable(String prefix) {
        String name = uniqueTableName(prefix);
        client.createTable(new CreateTableRequest(
                ACCOUNT, REGION, name,
                new KeySchema(new AttributeDefinition("pk", AttributeType.STRING), null),
                new ProvisionedThroughput(10L, 10L),
                List.of(), List.of(), null));
        awaitActive(name, 30_000);
        return name;
    }

    /** Polls DescribeTable until the table reaches ACTIVE or the timeout elapses. */
    private void awaitActive(String tableName, long timeoutMs) {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            try {
                var desc = client.describeTable(ACCOUNT, REGION, tableName);
                if (TableStatus.ACTIVE == desc.getStatus()) {
                    return;
                }
            } catch (Exception ignored) {
                // not yet visible — keep polling
            }
            sleep(200);
        }
        throw new RuntimeException("Table '" + tableName + "' did not reach ACTIVE within " + timeoutMs + "ms");
    }

    private void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting", e);
        }
    }

    /** Builds a single-attribute item map. */
    private Map<String, AttributeValue> attrs(String key, String value) {
        Map<String, AttributeValue> map = new HashMap<>();
        map.put(key, new AttributeValue(AttributeType.STRING, value));
        return map;
    }

    // ── 6.1: Strong consistency tests ────────────────────────────────────────

    /**
     * Validates: Requirement 5.1
     *
     * <p>PutItem followed immediately by GetItem with ConsistentRead=true must return
     * the just-written value (linearizability guarantee).
     */
    @Test
    void putItem_thenGetItemWithConsistentRead_returnsJustWrittenValue() {
        String table = createSimpleTable("strong-read");
        String pk = "pk-strong-001";
        Map<String, AttributeValue> item = attrs("status", "committed");

        client.putItem(table, pk, item);

        GetItemResult result = client.getItem(table, pk, true);

        assertTrue(result.isFound(),
                "ConsistentRead=true must find the item immediately after PutItem");
        assertEquals("committed", result.getItem().get("status").getValue(),
                "ConsistentRead=true must return the just-written value (linearizability)");
    }

    /**
     * Validates: Requirement 5.2
     *
     * <p>After a PutItem, the LeaderElectionService must report a valid current leader
     * for the replication group, confirming that ConsistentRead=true has a leader to
     * route to.
     */
    @Test
    void getItemWithConsistentRead_leaderExists_confirmsLeaderRouting() {
        String table = createSimpleTable("leader-routing");
        String pk = "pk-leader-001";

        client.putItem(table, pk, attrs("value", "leader-routed"));

        // Verify a leader exists — ConsistentRead=true routes exclusively to the leader
        Optional<String> leader = cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0");

        assertTrue(leader.isPresent(),
                "A current leader must exist so ConsistentRead=true can be routed to it");
        assertTrue(cluster.context().leaderElectionService().isLeaseValid("rg-0"),
                "The leader lease must be valid for ConsistentRead=true to be served");

        // Confirm the read itself succeeds via the leader
        GetItemResult result = client.getItem(table, pk, true);
        assertTrue(result.isFound(),
                "ConsistentRead=true must succeed when a valid leader holds the lease");
        assertEquals("leader-routed", result.getItem().get("value").getValue(),
                "ConsistentRead=true must return the written value via the leader");
    }

    /**
     * Validates: Requirement 5.4
     *
     * <p>After a node replacement (simulated failover), electLeader must succeed and
     * ConsistentRead=true must continue to be served correctly.
     *
     * <p>The LeaderElectionService tracks leaders by replicaId (e.g. "replica-0"),
     * while TestClusterManager tracks instances by nodeId (e.g. "sn-abc123"). We
     * replace any one instance to simulate a failover event, then force re-election
     * and verify the system recovers: a leader is elected and strong reads succeed.
     */
    @Test
    void consistentRead_afterLeaderFailover_routesToNewLeader() {
        String table = createSimpleTable("failover-read");
        String pk = "pk-failover-001";

        client.putItem(table, pk, attrs("data", "pre-failover"));

        // Verify a leader exists before failover
        assertTrue(cluster.context().leaderElectionService().getCurrentLeader("rg-0").isPresent(),
                "A leader must exist before the failover test");

        // Replace one instance to simulate a node failure
        String instanceToReplace = cluster.instanceIds().get(0);
        cluster.replaceNode(instanceToReplace);

        // Force re-election — must complete within 15s
        long deadline = System.currentTimeMillis() + 15_000;
        com.mycloud.dynamodb.consensus.ElectionResult electionResult = null;
        while (System.currentTimeMillis() < deadline) {
            electionResult = cluster.context().leaderElectionService().electLeader("rg-0");
            if (electionResult.isSuccess()) break;
            sleep(500);
        }

        assertNotNull(electionResult, "electLeader must return a result");
        assertTrue(electionResult.isSuccess(),
                "A new leader must be elected within 15s after node replacement");
        assertTrue(cluster.context().leaderElectionService().getCurrentLeader("rg-0").isPresent(),
                "getCurrentLeader must return a leader after re-election");

        // Write a new value and verify ConsistentRead=true works after failover
        client.putItem(table, pk, attrs("data", "post-failover"));

        GetItemResult result = client.getItem(table, pk, true);
        assertTrue(result.isFound(),
                "ConsistentRead=true must succeed after leader failover");
        assertEquals("post-failover", result.getItem().get("data").getValue(),
                "ConsistentRead=true must return the latest value after failover");
    }

    // ── 6.2: Eventual consistency tests ──────────────────────────────────────

    /**
     * Validates: Requirement 5.3
     *
     * <p>GetItem with ConsistentRead=false must succeed and return the written value.
     * Eventual consistency may be served by any healthy replica.
     */
    @Test
    void getItemWithEventualConsistency_succeedsAndReturnsWrittenValue() {
        String table = createSimpleTable("eventual-read");
        String pk = "pk-eventual-001";

        client.putItem(table, pk, attrs("mode", "eventual"));

        GetItemResult result = client.getItem(table, pk, false);

        assertTrue(result.isFound(),
                "ConsistentRead=false must find the item after PutItem");
        assertEquals("eventual", result.getItem().get("mode").getValue(),
                "ConsistentRead=false must return the written value");
    }

    /**
     * Validates: Requirement 5.5
     *
     * <p>After a write is committed (quorum of 2/3 replicas acknowledged), a subsequent
     * ConsistentRead=true must return the committed value even when one non-leader
     * replica is temporarily unavailable (replaced).
     */
    @Test
    void consistentRead_withOneReplicaUnavailable_returnsCommittedValue() {
        String table = createSimpleTable("quorum-read");
        String pk = "pk-quorum-001";

        // Write and confirm it's committed
        client.putItem(table, pk, attrs("committed", "true"));
        GetItemResult beforeFailure = client.getItem(table, pk, true);
        assertTrue(beforeFailure.isFound(),
                "Item must be readable before any replica is removed");

        // Remove one non-leader replica to simulate partial unavailability.
        // getCurrentLeader returns a replicaId (e.g. "replica-0"); we look up the
        // corresponding storageNodeId from the ReplicationGroup to find the leader's
        // instance, then pick any other instance as the non-leader to replace.
        String leaderReplicaId = cluster.context().leaderElectionService()
                .getCurrentLeader("rg-0")
                .orElseThrow(() -> new AssertionError("No leader found"));

        com.mycloud.dynamodb.model.ReplicationGroup rg = cluster.context()
                .replicationGroupRepository().findById("rg-0")
                .orElseThrow(() -> new AssertionError("ReplicationGroup rg-0 not found"));

        String leaderNodeId = rg.getReplicas().stream()
                .filter(r -> r.getReplicaId().equals(leaderReplicaId))
                .map(com.mycloud.dynamodb.model.Replica::getStorageNodeId)
                .findFirst()
                .orElse(null);

        // Pick any instance that is NOT the leader's storage node
        String nonLeaderInstanceId = cluster.instanceIds().stream()
                .filter(id -> !id.equals(leaderNodeId))
                .findFirst()
                .orElseThrow(() -> new AssertionError("No non-leader instance found"));

        cluster.replaceNode(nonLeaderInstanceId);

        // ConsistentRead=true must still return the committed value (quorum = 2/3 sufficient)
        GetItemResult afterFailure = client.getItem(table, pk, true);
        assertTrue(afterFailure.isFound(),
                "ConsistentRead=true must succeed even when one non-leader replica is unavailable");
        assertEquals("true", afterFailure.getItem().get("committed").getValue(),
                "ConsistentRead=true must return the committed value with quorum of 2/3 replicas");
    }

    // ── 6.3: Property test — monotonic read consistency ───────────────────────

    /**
     * Validates: Requirement 5.6
     *
     * <p>For all sequences of writes followed by ConsistentRead on the same key,
     * the read must never return a value older than the most recently committed write
     * (monotonic read property).
     *
     * <p>Generates a list of 2–10 string values, writes them sequentially to the same
     * key, and after each write verifies that ConsistentRead=true returns the value
     * just written — never an older one.
     *
     * <p>**Validates: Requirements 5.6**
     */
    @Property
    void consistentRead_afterSequentialWrites_neverReturnsOlderValue(
            @ForAll("writeSequences") List<String> values) {

        String pk = "c" + tryCounter.getAndIncrement();

        try {
            for (String value : values) {
                client.putItem(propTable, pk, attrs("val", value));

                GetItemResult result = client.getItem(propTable, pk, true);

                assertTrue(result.isFound(),
                        "ConsistentRead=true must find the item after each write (pk=" + pk + ")");
                assertEquals(value, result.getItem().get("val").getValue(),
                        "ConsistentRead=true must return the most recently written value, " +
                        "never an older one (monotonic read property). " +
                        "Expected '" + value + "' but got '" +
                        result.getItem().get("val").getValue() + "'");
            }
        } finally {
            client.deleteItem(propTable, pk);
        }
    }

    // ── Arbitrary providers ───────────────────────────────────────────────────

    /**
     * Generates lists of 2–10 distinct string values for the monotonic read property test.
     * Each value is 1–16 alphanumeric characters.
     */
    @Provide
    Arbitrary<List<String>> writeSequences() {
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(16)
                .list().ofMinSize(2).ofMaxSize(10).uniqueElements();
    }
}

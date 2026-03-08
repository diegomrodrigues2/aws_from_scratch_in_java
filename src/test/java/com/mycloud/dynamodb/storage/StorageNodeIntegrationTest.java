package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.model.WALEntry;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Integration test that exercises the full Java↔C++ cycle via a real finch container.
 *
 * <p>Validates: Requirements 10.3, NF-3.1
 *
 * <p>This test is disabled by default because it requires:
 * <ul>
 *   <li>finch installed and running</li>
 *   <li>{@code storage-node:latest} image (built from {@code Dockerfile.storage-node})</li>
 * </ul>
 *
 * <p>Run it explicitly with: {@code mvn test -Dgroups=integration}
 */
@Tag("integration")
@Disabled("Requires finch and storage-node:latest image")
class StorageNodeIntegrationTest {

    private static final int PORT = 19090;
    private static final String NODE_ID = "integration-test-node";
    private static final String CONTAINER_NAME = "storage-node-it-test";
    private static final int READY_POLL_ATTEMPTS = 30;
    private static final long READY_POLL_SLEEP_MS = 1_000L;

    private static GrpcStorageNodeAdapter adapter;

    // -------------------------------------------------------------------------
    // Lifecycle
    // -------------------------------------------------------------------------

    @BeforeAll
    static void startContainer() throws Exception {
        buildImage();
        startContainerProcess();
        adapter = createAdapter();
        waitUntilReady(adapter);
    }

    @AfterAll
    static void stopContainer() throws Exception {
        if (adapter != null) {
            adapter.shutdown();
        }
        runFinch("stop", CONTAINER_NAME);
        runFinch("rm", CONTAINER_NAME);
    }

    // -------------------------------------------------------------------------
    // Tests — one operation per test method
    // -------------------------------------------------------------------------

    /** Validates: Requirements 10.3 — appendWAL → readWAL round-trip via container. */
    @Test
    void appendAndReadWAL() {
        WALEntry entry = new WALEntry(
                0L, "partition-1", OperationType.PUT_ITEM,
                "pk-wal-test", "sk-wal-test",
                Map.of("attr1", new AttributeValue(AttributeType.STRING, "hello")),
                System.currentTimeMillis(), "");

        adapter.appendWAL(entry);

        WALEntry read = adapter.readWAL(1L);
        assertNotNull(read);
        assertEquals("pk-wal-test", read.getPartitionKey());
        assertEquals("sk-wal-test", read.getSortKey());
        assertEquals(OperationType.PUT_ITEM, read.getOperationType());
    }

    /** Validates: Requirements 10.3 — putItem → getItem round-trip via container. */
    @Test
    void putAndGetItem() {
        Map<String, AttributeValue> attrs = Map.of(
                "name", new AttributeValue(AttributeType.STRING, "Alice"),
                "age",  new AttributeValue(AttributeType.NUMBER, "30"));

        adapter.putItem("users", "alice", attrs);

        ItemResult result = adapter.getItem("users", "alice");
        assertNotNull(result);
        assertEquals("users", result.getPartitionKey());
        assertEquals("alice", result.getSortKey());
        assertEquals("Alice", result.getAttributes().get("name").getValue().toString());
    }

    /** Validates: Requirements 10.3 — deleteItem removes item from container. */
    @Test
    void deleteItem() {
        adapter.putItem("users", "to-delete",
                Map.of("x", new AttributeValue(AttributeType.STRING, "temp")));

        adapter.deleteItem("users", "to-delete");

        ItemResult result = adapter.getItem("users", "to-delete");
        assertNull(result, "item should not exist after deletion");
    }

    /** Validates: Requirements 10.3 — rangeScan returns ordered items within range. */
    @Test
    void rangeScan() {
        adapter.putItem("scores", "a", Map.of("v", new AttributeValue(AttributeType.NUMBER, "1")));
        adapter.putItem("scores", "b", Map.of("v", new AttributeValue(AttributeType.NUMBER, "2")));
        adapter.putItem("scores", "c", Map.of("v", new AttributeValue(AttributeType.NUMBER, "3")));
        adapter.putItem("scores", "d", Map.of("v", new AttributeValue(AttributeType.NUMBER, "4")));

        List<ItemResult> results = adapter.rangeScan("scores", new SortKeyRange("a", "c"));

        assertEquals(3, results.size());
        assertEquals("a", results.get(0).getSortKey());
        assertEquals("b", results.get(1).getSortKey());
        assertEquals("c", results.get(2).getSortKey());
    }

    /** Validates: Requirements 10.3, NF-3.1 — getStatus returns healthy node info. */
    @Test
    void getStatus() {
        StorageNodeStatus status = adapter.getStatus();

        assertNotNull(status);
        assertEquals(NODE_ID, status.getNodeId());
        assertEquals(NodeHealth.HEALTHY, status.getHealth());
        assertTrue(status.getUptimeMs() >= 0);
        assertTrue(status.getDiskUsageBytes() >= 0);
        assertTrue(status.getWalSizeBytes() >= 0);
    }

    /** Validates: Requirements 10.3 — checkpoint completes without error. */
    @Test
    void checkpoint() {
        adapter.putItem("cp-test", "key1",
                Map.of("data", new AttributeValue(AttributeType.STRING, "value1")));

        // checkpoint() must not throw
        adapter.checkpoint();

        StorageNodeStatus status = adapter.getStatus();
        assertTrue(status.getLastCheckpointLSN() >= 0);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static void buildImage() throws Exception {
        runFinch("build", "-t", "storage-node:latest", "-f", "Dockerfile.storage-node", ".");
    }

    private static void startContainerProcess() throws Exception {
        runFinch("run", "-d",
                "--name", CONTAINER_NAME,
                "-e", "NODE_ID=" + NODE_ID,
                "-e", "PORT=" + PORT,
                "-e", "DATA_DIR=/data",
                "-p", PORT + ":" + PORT,
                "storage-node:latest");
    }

    private static GrpcStorageNodeAdapter createAdapter() {
        StorageNodeConfig config = StorageNodeConfig.builder()
                .nodeId(NODE_ID)
                .host("localhost")
                .port(PORT)
                .build();
        return new GrpcStorageNodeAdapter(config);
    }

    private static void waitUntilReady(GrpcStorageNodeAdapter adapterToProbe) throws InterruptedException {
        for (int attempt = 1; attempt <= READY_POLL_ATTEMPTS; attempt++) {
            try {
                adapterToProbe.getStatus();
                return; // container is ready
            } catch (Exception ignored) {
                Thread.sleep(READY_POLL_SLEEP_MS);
            }
        }
        throw new IllegalStateException(
                "Container " + CONTAINER_NAME + " did not become ready after "
                + READY_POLL_ATTEMPTS + " attempts");
    }

    /**
     * Runs a finch command, waits for it to complete, and throws if it exits non-zero.
     * Output is printed to stdout for CI visibility.
     */
    private static void runFinch(String... args) throws Exception {
        String[] cmd = new String[args.length + 1];
        cmd[0] = "finch";
        System.arraycopy(args, 0, cmd, 1, args.length);

        Process process = new ProcessBuilder(cmd)
                .redirectErrorStream(true)
                .start();

        try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(process.getInputStream()))) {
            reader.lines().forEach(line -> System.out.println("[finch] " + line));
        }

        int exitCode = process.waitFor();
        if (exitCode != 0) {
            throw new RuntimeException(
                    "finch command failed (exit " + exitCode + "): " + String.join(" ", cmd));
        }
    }
}

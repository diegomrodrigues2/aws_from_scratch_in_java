package com.mycloud.dynamodb.integration;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.RoundRobinStrategy;
import com.mycloud.compute.ComputeServiceConfig;
import com.mycloud.compute.ComputeServiceContext;
import com.mycloud.compute.ComputeServiceFactory;
import com.mycloud.compute.vmm.ContainerVMMProvider;
import com.mycloud.compute.vmm.ContainerVMMProviderFactory;
import com.mycloud.compute.vmm.ContainerRuntimeConfig;
import com.mycloud.core.identity.Principal;
import com.mycloud.core.policy.Effect;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.PolicyRepository;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.DynamoDBServiceConfig;
import com.mycloud.dynamodb.DynamoDBServiceContext;
import com.mycloud.dynamodb.DynamoDBServiceFactory;
import com.mycloud.dynamodb.api.DynamoDBClient;
import com.mycloud.dynamodb.storage.GrpcStorageNodeAdapterFactory;
import com.mycloud.dynamodb.storage.StorageNodeManagerFacade;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Central lifecycle manager for the integration test cluster.
 *
 * <p>Launches real C++ StorageNode containers via {@link ComputeServiceFactory} configured
 * with {@link ContainerVMMProviderFactory} (finch runtime). Each node runs the
 * {@code storage-node:latest} image with proper env vars (NODE_ID, PORT, DATA_DIR) and
 * a unique host port binding so the Java gRPC adapters can reach them on {@code localhost}.
 *
 * <p>Build the image before running tests:
 * <pre>
 *   finch build -f Dockerfile.storage-node -t storage-node:latest .
 * </pre>
 *
 * <p>Requirements: 1.1, 1.4, 1.6, 16.1, 16.2, 16.3, 16.7
 */
public class TestClusterManager {

    static final String IMAGE = "storage-node:latest";
    static final String SERVICE_ID = "dynamodb-storage";
    static final int CONTAINER_PORT = 9090;

    /** Base host port; each node gets BASE_PORT + offset (unique per JVM run). */
    private static final int BASE_HOST_PORT = 19200;
    private static final AtomicInteger portOffset = new AtomicInteger(0);

    private static final Duration DEFAULT_HEALTH_TIMEOUT = Duration.ofSeconds(60);
    private static final String[] AZS = {"az-a", "az-b", "az-c", "az-d", "az-e"};

    private final ClusterConfig config;

    private ServiceRegistry serviceRegistry;
    private ComputeServiceContext computeContext;
    private DynamoDBServiceContext dynamoContext;
    private DynamoDBClient dynamoDBClient;
    private ClusterHealthPoller healthPoller;

    /** instanceId → nodeId */
    private final Map<String, String> instanceToNodeId = new HashMap<>();
    /** nodeId → host port on localhost */
    private final Map<String, Integer> nodeToHostPort = new HashMap<>();

    public TestClusterManager() {
        this(new ClusterConfig(3, DEFAULT_HEALTH_TIMEOUT, Duration.ofSeconds(5), IMAGE, Map.of()));
    }

    public TestClusterManager(ClusterConfig config) {
        this.config = config;
    }

    /**
     * Starts {@code nodeCount} real C++ StorageNode containers via finch and waits for
     * all of them to report {@code NodeHealth.HEALTHY} via gRPC GetStatus.
     *
     * <p>Requirements: 1.1, 1.2, 1.3, 1.5, 16.1, 16.2, 16.3
     */
    public void startCluster(int nodeCount) {
        if (nodeCount < 1 || nodeCount > 5) {
            throw new IllegalArgumentException("nodeCount must be between 1 and 5, got: " + nodeCount);
        }

        System.out.println("[TestClusterManager] Starting " + nodeCount + "-node cluster via finch...");

        serviceRegistry = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        MetricsCollector metrics = new MetricsCollector(new InMemoryMetricsRepository());
        LoadBalancer lb = new LoadBalancer(serviceRegistry, new RoundRobinStrategy());

        ComputeServiceConfig computeConfig = new ComputeServiceConfig(
            lockManager, serviceRegistry, lb, buildPermissivePep(), metrics,
            null, ContainerVMMProviderFactory::new, false
        );
        computeContext = ComputeServiceFactory.create(computeConfig);

        // Create a ContainerVMMProvider directly for env-var + port-binding aware launches
        ContainerVMMProvider vmmProvider = (ContainerVMMProvider)
            new ContainerVMMProviderFactory(new ContainerRuntimeConfig("finch", 60)).createProvider();

        Principal principal = systemPrincipal();

        for (int i = 0; i < nodeCount; i++) {
            String nodeId = "sn-" + UUID.randomUUID().toString().substring(0, 8);
            String az = AZS[i % AZS.length];
            int hostPort = BASE_HOST_PORT + portOffset.getAndIncrement();

            System.out.printf("[TestClusterManager] Launching %s on localhost:%d (AZ=%s)%n",
                nodeId, hostPort, az);

            // Env vars forwarded into the container
            Map<String, String> envVars = new HashMap<>(config.extraEnvVars());
            envVars.put("NODE_ID", nodeId);
            envVars.put("PORT", String.valueOf(CONTAINER_PORT));
            envVars.put("DATA_DIR", "/data");
            envVars.put("AZ", az);

            // Host port → container port
            Map<Integer, Integer> portBindings = Map.of(hostPort, CONTAINER_PORT);

            // Launch via ContainerVMMProvider (finch run -d -e ... -p hostPort:9090 storage-node:latest)
            vmmProvider.createVM(nodeId, 1, 512, config.baseImageTag(), envVars, portBindings);

            // Track instance for lifecycle management
            String instanceId = nodeId;
            instanceToNodeId.put(instanceId, nodeId);
            nodeToHostPort.put(nodeId, hostPort);

            // Register in Service Discovery with localhost so gRPC adapters can connect
            serviceRegistry.register(new ServiceInstance(
                SERVICE_ID, nodeId, "localhost", hostPort, "1.0.0", "/health",
                Map.of("az", az, "instanceId", instanceId, "runtime", "finch"),
                HealthStatus.HEALTHY
            ));

            System.out.printf("[TestClusterManager] Registered %s → localhost:%d%n", nodeId, hostPort);
        }

        healthPoller = new ClusterHealthPoller(serviceRegistry);

        System.out.println("[TestClusterManager] Waiting for all nodes to become HEALTHY...");
        try {
            healthPoller.waitForHealthy(new ArrayList<>(nodeToHostPort.keySet()), config.healthTimeout());
        } catch (Exception e) {
            teardown();
            throw new RuntimeException("Cluster failed to start: " + e.getMessage(), e);
        }

        DynamoDBServiceConfig dynamoConfig = new DynamoDBServiceConfig(
            lockManager, serviceRegistry, buildPermissivePep(), metrics,
            new GrpcStorageNodeAdapterFactory(),
            new ComputeBackedStorageNodeManager(vmmProvider, serviceRegistry, principal)
        );
        dynamoContext = DynamoDBServiceFactory.create(dynamoConfig);

        // Build real GrpcStorageNodeAdapters pointing at the finch containers
        List<com.mycloud.dynamodb.storage.StorageNodeAdapter> adapters = new ArrayList<>();
        for (Map.Entry<String, Integer> entry : nodeToHostPort.entrySet()) {
            String nId  = entry.getKey();
            int hPort   = entry.getValue();
            String az   = serviceRegistry.getAllInstances(SERVICE_ID).stream()
                .filter(si -> si.instanceId().equals(nId))
                .findFirst()
                .map(si -> si.metadata().getOrDefault("az", "az-a"))
                .orElse("az-a");
            adapters.add(new com.mycloud.dynamodb.storage.GrpcStorageNodeAdapter(
                com.mycloud.dynamodb.storage.StorageNodeConfig.builder()
                    .nodeId(nId).host("localhost").port(hPort)
                    .availabilityZone(az).build()));
        }

        // Wire a real PartitionContext with live gRPC adapters
        com.mycloud.dynamodb.pipeline.PartitionContext realCtx =
            new com.mycloud.dynamodb.pipeline.PartitionContext(
                "partition-0", "rg-0",
                nodeToHostPort.keySet().iterator().next(), adapters);

        com.mycloud.dynamodb.operation.ItemOperationService realItemOps =
            new com.mycloud.dynamodb.operation.ItemOperationService(
                dynamoContext.writePipeline(), dynamoContext.readPipeline(), realCtx,
                dynamoContext.indexManager());

        // Register a ReplicationGroup and elect a leader so ReadPipeline lease checks pass
        List<com.mycloud.dynamodb.model.Replica> replicas = new ArrayList<>();
        int replicaIdx = 0;
        for (Map.Entry<String, Integer> entry : nodeToHostPort.entrySet()) {
            String nId = entry.getKey();
            String az  = serviceRegistry.getAllInstances(SERVICE_ID).stream()
                .filter(si -> si.instanceId().equals(nId))
                .findFirst()
                .map(si -> si.metadata().getOrDefault("az", "az-a"))
                .orElse("az-a");
            com.mycloud.dynamodb.model.ReplicaRole role = replicaIdx == 0
                ? com.mycloud.dynamodb.model.ReplicaRole.LEADER
                : com.mycloud.dynamodb.model.ReplicaRole.FOLLOWER;
            replicas.add(new com.mycloud.dynamodb.model.Replica(
                "replica-" + replicaIdx, nId, az, role,
                com.mycloud.dynamodb.model.ReplicaStatus.HEALTHY, 0L));
            replicaIdx++;
        }
        dynamoContext.replicationGroupRepository().save(
            new com.mycloud.dynamodb.model.ReplicationGroup(
                "rg-0", "partition-0", replicas, "replica-0", 1L));
        dynamoContext.leaderElectionService().electLeader("rg-0");

        dynamoDBClient = new DynamoDBClient(dynamoContext, realItemOps);

        System.out.println("[TestClusterManager] Cluster ready.");
    }

    /**
     * Terminates all containers via finch and verifies no orphans remain.
     *
     * <p>Requirements: 1.4, 16.7, NF-2.2
     */
    public void teardown() {
        System.out.println("[TestClusterManager] Tearing down cluster...");

        for (String nodeId : new ArrayList<>(nodeToHostPort.keySet())) {
            try {
                new ProcessBuilder("finch", "rm", "-f", nodeId).start().waitFor();
                serviceRegistry.deregister(SERVICE_ID, nodeId);
                System.out.println("[TestClusterManager] Removed container: " + nodeId);
            } catch (Exception e) {
                System.err.println("[TestClusterManager] Failed to remove " + nodeId + ": " + e.getMessage());
            }
        }

        instanceToNodeId.clear();
        nodeToHostPort.clear();
        verifyNoOrphanedContainers();
        System.out.println("[TestClusterManager] Teardown complete.");
    }

    /**
     * Terminates one node and launches a replacement. Used by crash/failover tests.
     *
     * <p>Requirements: 1.6, 16.4, 16.5, 16.6
     */
    public String replaceNode(String instanceId) {
        String nodeId = instanceToNodeId.get(instanceId);
        if (nodeId == null) throw new IllegalArgumentException("Unknown instanceId: " + instanceId);

        int hostPort = nodeToHostPort.get(nodeId);
        String az = serviceRegistry.getAllInstances(SERVICE_ID).stream()
            .filter(si -> si.instanceId().equals(nodeId))
            .findFirst()
            .map(si -> si.metadata().getOrDefault("az", "az-a"))
            .orElse("az-a");

        System.out.printf("[TestClusterManager] Replacing %s (port %d)...%n", nodeId, hostPort);

        // Terminate old container
        try {
            new ProcessBuilder("finch", "rm", "-f", nodeId).start().waitFor();
        } catch (Exception e) {
            System.err.println("[TestClusterManager] Failed to remove " + nodeId + ": " + e.getMessage());
        }
        serviceRegistry.deregister(SERVICE_ID, nodeId);
        instanceToNodeId.remove(instanceId);
        nodeToHostPort.remove(nodeId);

        // Launch replacement on same port
        String newNodeId = "sn-" + UUID.randomUUID().toString().substring(0, 8);
        Map<String, String> envVars = new HashMap<>(config.extraEnvVars());
        envVars.put("NODE_ID", newNodeId);
        envVars.put("PORT", String.valueOf(CONTAINER_PORT));
        envVars.put("DATA_DIR", "/data");
        envVars.put("AZ", az);

        try {
            new ProcessBuilder(buildFinchRunCmd(newNodeId, hostPort, envVars)).start().waitFor();
        } catch (Exception e) {
            throw new RuntimeException("Failed to launch replacement node: " + e.getMessage(), e);
        }

        String newInstanceId = newNodeId;
        instanceToNodeId.put(newInstanceId, newNodeId);
        nodeToHostPort.put(newNodeId, hostPort);

        serviceRegistry.register(new ServiceInstance(
            SERVICE_ID, newNodeId, "localhost", hostPort, "1.0.0", "/health",
            Map.of("az", az, "instanceId", newInstanceId, "runtime", "finch"),
            HealthStatus.HEALTHY
        ));

        // Wait for replacement to become healthy
        healthPoller.waitForState(newNodeId,
            com.mycloud.dynamodb.model.NodeHealth.HEALTHY, config.healthTimeout());

        System.out.printf("[TestClusterManager] Replacement %s ready on port %d%n", newNodeId, hostPort);
        return newInstanceId;
    }

    public DynamoDBClient client() { return dynamoDBClient; }
    public DynamoDBServiceContext context() { return dynamoContext; }
    public List<String> instanceIds() { return new ArrayList<>(instanceToNodeId.keySet()); }
    public ClusterHealthPoller healthPoller() { return healthPoller; }
    public ComputeServiceContext computeContext() { return computeContext; }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private List<String> buildFinchRunCmd(String nodeId, int hostPort, Map<String, String> envVars) {
        List<String> cmd = new ArrayList<>();
        cmd.add("finch"); cmd.add("run"); cmd.add("-d");
        cmd.add("--name"); cmd.add(nodeId);
        cmd.add("-p"); cmd.add(hostPort + ":" + CONTAINER_PORT);
        for (Map.Entry<String, String> e : envVars.entrySet()) {
            cmd.add("-e"); cmd.add(e.getKey() + "=" + e.getValue());
        }
        cmd.add(config.baseImageTag());
        return cmd;
    }

    private void verifyNoOrphanedContainers() {
        try {
            Process p = new ProcessBuilder("finch", "ps", "-a", "--format", "{{.Names}}").start();
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
                r.lines()
                 .filter(l -> l.startsWith("sn-"))
                 .forEach(l -> {
                     System.err.println("[TestClusterManager] WARNING: orphaned container: " + l);
                     try { new ProcessBuilder("finch", "rm", "-f", l).start().waitFor(); }
                     catch (Exception ignored) {}
                 });
            }
            p.waitFor();
        } catch (Exception e) {
            System.err.println("[TestClusterManager] Could not verify containers: " + e.getMessage());
        }
    }

    private Principal systemPrincipal() {
        return new Principal() {
            @Override public String getId() { return "test-system"; }
            @Override public String getAccountId() { return "test-account"; }
            @Override public String getOrgId() { return "test-org"; }
            @Override public Set<String> getRoles() { return Set.of("admin"); }
        };
    }

    private PolicyEnforcementPoint buildPermissivePep() {
        return new PolicyEnforcementPoint(new PolicyDecisionPoint(new AlwaysAllowPolicyRepository()));
    }

    // -------------------------------------------------------------------------
    // Inner classes
    // -------------------------------------------------------------------------

    private static class AlwaysAllowPolicyRepository implements PolicyRepository {
        private static final Policy ALLOW_ALL = new Policy("allow-all", "allow-all",
            List.of(new PolicyStatement(Effect.ALLOW, Set.of("dynamodb:*"), Set.of("*"), null)));
        @Override public Optional<Policy> findById(String id) { return Optional.of(ALLOW_ALL); }
        @Override public Set<Policy> findByPrincipalId(String id) { return Set.of(ALLOW_ALL); }
        @Override public Set<Policy> findByRole(String role) { return Set.of(ALLOW_ALL); }
        @Override public void save(Policy p) {}
        @Override public void attachToPrincipal(String policyId, String principalId) {}
        @Override public void attachToRole(String policyId, String role) {}
        @Override public void delete(String id) {}
    }

    /** StorageNodeManagerFacade backed by the real compute module. */
    private static class ComputeBackedStorageNodeManager implements StorageNodeManagerFacade {
        private final ContainerVMMProvider vmmProvider;
        private final ServiceRegistry serviceRegistry;

        ComputeBackedStorageNodeManager(ContainerVMMProvider vmmProvider,
                                        ServiceRegistry serviceRegistry,
                                        Principal principal) {
            this.vmmProvider = vmmProvider;
            this.serviceRegistry = serviceRegistry;
        }

        @Override
        public Map<String, com.mycloud.dynamodb.storage.StorageNodeInfo> getNodes() {
            Map<String, com.mycloud.dynamodb.storage.StorageNodeInfo> nodes = new HashMap<>();
            serviceRegistry.getAllInstances(SERVICE_ID).forEach(si ->
                nodes.put(si.instanceId(), new com.mycloud.dynamodb.storage.StorageNodeInfo(
                    si.instanceId(), si.metadata().getOrDefault("az", "unknown"),
                    si.host(), si.port(), com.mycloud.dynamodb.model.NodeHealth.HEALTHY
                ))
            );
            return nodes;
        }

        @Override
        public com.mycloud.dynamodb.model.StorageNodeStatus healthCheck(String nodeId) {
            // Delegated to ClusterHealthPoller / gRPC GetStatus in real tests
            return new com.mycloud.dynamodb.model.StorageNodeStatus(
                nodeId, "az-1", com.mycloud.dynamodb.model.NodeHealth.HEALTHY, 0L, 0L, 0L, 0L);
        }

        @Override
        public com.mycloud.dynamodb.storage.StorageNodeInfo replaceUnhealthyNode(String nodeId) {
            try { vmmProvider.terminateVM(nodeId); } catch (Exception ignored) {}
            return new com.mycloud.dynamodb.storage.StorageNodeInfo(
                nodeId + "-replaced", "az-1",
                "localhost", CONTAINER_PORT, com.mycloud.dynamodb.model.NodeHealth.STARTING);
        }
    }
}

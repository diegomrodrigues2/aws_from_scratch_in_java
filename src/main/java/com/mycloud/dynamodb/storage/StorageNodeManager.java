package com.mycloud.dynamodb.storage;

import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.api.ComputeAPI;
import com.mycloud.compute.api.TerminateInstancesCommand;
import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.compute.storage.StorageService;
import com.mycloud.core.identity.Principal;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.StorageNodeStatus;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;

/**
 * Manages the lifecycle of storage node containers for the DynamoDB storage layer.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>Launch storage node containers via {@link ComputeAPI} (RunInstances) with VPC isolation,
 *       using {@code finch} as the container runtime.</li>
 *   <li>Terminate storage node containers.</li>
 *   <li>Perform health checks and automatically replace unhealthy nodes.</li>
 *   <li>Register/deregister nodes in the {@link ServiceRegistry} (Service Discovery).</li>
 * </ul>
 *
 * <p>An in-memory map (nodeId → {@link StorageNodeInfo}) tracks all launched nodes.
 *
 * <p>Satisfies Requirements 6.1, 6.7, 6.8.
 */
public class StorageNodeManager implements StorageNodeManagerFacade {

    private static final Logger LOG = Logger.getLogger(StorageNodeManager.class.getName());

    /** Service ID used when registering storage nodes in Service Discovery. */
    static final String STORAGE_NODE_SERVICE_ID = "dynamodb-storage-node";

    /** Default gRPC port for storage node containers. */
    private static final int DEFAULT_STORAGE_PORT = 9090;

    /** Container image for the C++ storage node (launched via finch). */
    private static final String STORAGE_NODE_IMAGE = "storage-node:latest";

    private final ComputeAPI computeAPI;
    private final AdmissionService admissionService;
    private final InstanceRepository instanceRepository;
    private final InstanceStateMachine instanceStateMachine;
    private final StorageService storageService;
    private final ServiceRegistry serviceRegistry;
    private final StorageNodeAdapterFactory adapterFactory;
    private final Principal systemPrincipal;

    /** Live registry of all nodes launched by this manager. */
    private final ConcurrentHashMap<String, StorageNodeInfo> nodes = new ConcurrentHashMap<>();

    public StorageNodeManager(ComputeAPI computeAPI,
                              AdmissionService admissionService,
                              InstanceRepository instanceRepository,
                              InstanceStateMachine instanceStateMachine,
                              StorageService storageService,
                              ServiceRegistry serviceRegistry,
                              StorageNodeAdapterFactory adapterFactory,
                              Principal systemPrincipal) {
        this.computeAPI = Objects.requireNonNull(computeAPI, "computeAPI must not be null");
        this.admissionService = Objects.requireNonNull(admissionService, "admissionService must not be null");
        this.instanceRepository = Objects.requireNonNull(instanceRepository, "instanceRepository must not be null");
        this.instanceStateMachine = Objects.requireNonNull(instanceStateMachine, "instanceStateMachine must not be null");
        this.storageService = Objects.requireNonNull(storageService, "storageService must not be null");
        this.serviceRegistry = Objects.requireNonNull(serviceRegistry, "serviceRegistry must not be null");
        this.adapterFactory = Objects.requireNonNull(adapterFactory, "adapterFactory must not be null");
        this.systemPrincipal = Objects.requireNonNull(systemPrincipal, "systemPrincipal must not be null");
    }

    /**
     * Launches a new storage node container in the given availability zone.
     *
     * <p>The container is started via {@link ComputeAPI#runInstances} (RunInstances),
     * which uses {@code finch} as the container runtime with VPC network isolation.
     * After launch, the node is registered in Service Discovery.
     *
     * @param availabilityZone the AZ in which to place the storage node
     * @param config           node configuration (nodeId, host, port)
     * @return info about the launched node
     */
    public StorageNodeInfo launchStorageNode(String availabilityZone, StorageNodeConfig config) {
        Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        Objects.requireNonNull(config, "config must not be null");

        String nodeId = config.getNodeId() != null ? config.getNodeId() : generateNodeId();
        String host = config.getHost() != null ? config.getHost() : nodeId + ".storage.internal";
        int port = config.getPort() > 0 ? config.getPort() : DEFAULT_STORAGE_PORT;

        LOG.info("Launching storage node " + nodeId + " in AZ " + availabilityZone
                + " via finch container runtime");

        // Build the LaunchRequest for the compute module.
        // The container runtime (finch) is configured at the VMM layer via ContainerRuntimeConfig.
        LaunchRequest launchRequest = new LaunchRequest(
                UUID.randomUUID().toString(),   // requestId
                "system",                        // accountId
                availabilityZone,                // region (AZ used as region here)
                UUID.randomUUID().toString(),    // clientToken
                "storage-node.medium",           // instanceTypeId
                STORAGE_NODE_IMAGE,              // imageId — finch container image
                "subnet-storage-" + availabilityZone, // subnetId (VPC isolation)
                Collections.emptyList(),         // securityGroupIds
                Collections.emptyList(),         // blockDeviceMappings
                buildUserData(nodeId, port, config.getEncryptionKey(), config.getDataDir()),     // userData — node config passed to container
                1,                               // minCount
                1,                               // maxCount
                null,                            // placementGroupId
                availabilityZone,                // availabilityZone
                Map.of(
                        "service", STORAGE_NODE_SERVICE_ID,
                        "nodeId", nodeId,
                        "runtime", "finch"
                ),
                System.currentTimeMillis(),      // createdAt
                UUID.randomUUID().toString()     // payloadHash
        );

        List<String> instanceIds = computeAPI.runInstances(launchRequest, systemPrincipal);
        String instanceId = instanceIds.isEmpty() ? nodeId : instanceIds.get(0);

        LOG.info("Storage node container launched: instanceId=" + instanceId
                + ", nodeId=" + nodeId + ", az=" + availabilityZone);

        StorageNodeInfo info = new StorageNodeInfo(nodeId, availabilityZone, host, port, NodeHealth.STARTING);
        nodes.put(nodeId, info);

        registerInServiceDiscovery(info, instanceId);

        return info;
    }

    /**
     * Terminates the storage node container identified by {@code nodeId}.
     *
     * <p>The node is deregistered from Service Discovery before termination.
     *
     * @param nodeId the ID of the node to terminate
     */
    public void terminateStorageNode(String nodeId) {
        Objects.requireNonNull(nodeId, "nodeId must not be null");

        StorageNodeInfo info = nodes.get(nodeId);
        if (info == null) {
            LOG.warning("terminateStorageNode: node not found: " + nodeId);
            return;
        }

        LOG.info("Terminating storage node " + nodeId);

        // Update local state to STOPPING before deregistering
        nodes.put(nodeId, info.withStatus(NodeHealth.STOPPING));

        deregisterFromServiceDiscovery(nodeId);

        // Terminate the underlying compute instance via TerminateInstancesCommand
        try {
            new TerminateInstancesCommand(
                    List.of(nodeId),
                    instanceRepository,
                    instanceStateMachine,
                    storageService,
                    systemPrincipal
            ).execute();
        } catch (Exception e) {
            // Log and continue — the node may already be gone
            LOG.warning("Failed to terminate compute instance for node " + nodeId + ": " + e.getMessage());
        }

        nodes.remove(nodeId);
        LOG.info("Storage node " + nodeId + " terminated and removed from registry");
    }

    /**
     * Performs a health check on the given storage node.
     *
     * <p>Delegates to the {@link StorageNodeAdapter} obtained from the factory
     * and returns the node's reported {@link StorageNodeStatus}.
     *
     * @param nodeId the ID of the node to check
     * @return the current status, or a synthetic UNHEALTHY status if the node is unknown
     */
    public StorageNodeStatus healthCheck(String nodeId) {
        Objects.requireNonNull(nodeId, "nodeId must not be null");

        StorageNodeInfo info = nodes.get(nodeId);
        if (info == null) {
            LOG.warning("healthCheck: node not found: " + nodeId);
            return new StorageNodeStatus(nodeId, "unknown", NodeHealth.UNHEALTHY, 0, 0, 0, 0);
        }

        StorageNodeConfig config = StorageNodeConfig.builder()
                .nodeId(nodeId)
                .host(info.getHost())
                .port(info.getPort())
                .availabilityZone(info.getAvailabilityZone())
                .build();

        try {
            StorageNodeAdapter adapter = adapterFactory.create(config);
            StorageNodeStatus status = adapter.getStatus();

            // Sync local health state with reported health
            NodeHealth reportedHealth = status.getHealth();
            if (reportedHealth != info.getStatus()) {
                nodes.put(nodeId, info.withStatus(reportedHealth));
            }

            return status;
        } catch (Exception e) {
            LOG.warning("healthCheck failed for node " + nodeId + ": " + e.getMessage());
            nodes.put(nodeId, info.withStatus(NodeHealth.UNHEALTHY));
            return new StorageNodeStatus(nodeId, info.getAvailabilityZone(),
                    NodeHealth.UNHEALTHY, 0, 0, 0, 0);
        }
    }

    /**
     * Replaces an unhealthy node by terminating it and launching a new one in the same AZ.
     *
     * <p>This implements the auto-healing behaviour required by Requirement 6.7:
     * when a node fails health checks, the manager terminates the old container
     * and starts a fresh one in the same availability zone.
     *
     * @param nodeId the ID of the unhealthy node to replace
     * @return info about the newly launched replacement node
     */
    public StorageNodeInfo replaceUnhealthyNode(String nodeId) {
        Objects.requireNonNull(nodeId, "nodeId must not be null");

        StorageNodeInfo existing = nodes.get(nodeId);
        if (existing == null) {
            throw new IllegalArgumentException("Node not found: " + nodeId);
        }

        String az = existing.getAvailabilityZone();
        LOG.info("Replacing unhealthy node " + nodeId + " in AZ " + az);

        terminateStorageNode(nodeId);

        String newNodeId = generateNodeId();
        StorageNodeConfig newConfig = StorageNodeConfig.builder()
                .nodeId(newNodeId)
                .host(newNodeId + ".storage.internal")
                .port(existing.getPort())
                .availabilityZone(az)
                .build();

        StorageNodeInfo replacement = launchStorageNode(az, newConfig);
        LOG.info("Replacement node launched: " + replacement.getNodeId()
                + " replacing " + nodeId + " in AZ " + az);
        return replacement;
    }

    /** Returns an unmodifiable view of all currently tracked nodes. */
    public Map<String, StorageNodeInfo> getNodes() {
        return Collections.unmodifiableMap(nodes);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void registerInServiceDiscovery(StorageNodeInfo info, String instanceId) {
        ServiceInstance serviceInstance = new ServiceInstance(
                STORAGE_NODE_SERVICE_ID,
                info.getNodeId(),
                info.getHost(),
                info.getPort(),
                "1.0",
                "http://" + info.getHost() + ":" + info.getPort() + "/health",
                Map.of(
                        "availabilityZone", info.getAvailabilityZone(),
                        "instanceId", instanceId,
                        "runtime", "finch"
                ),
                HealthStatus.HEALTHY
        );
        serviceRegistry.register(serviceInstance);
        LOG.info("Registered storage node " + info.getNodeId() + " in Service Discovery");
    }

    private void deregisterFromServiceDiscovery(String nodeId) {
        serviceRegistry.deregister(STORAGE_NODE_SERVICE_ID, nodeId);
        LOG.info("Deregistered storage node " + nodeId + " from Service Discovery");
    }

    /**
     * Builds the userData string passed to the container on launch.
     *
     * <p>The finch container reads these as environment variables:
     * <ul>
     *   <li>{@code NODE_ID} — unique identifier for this storage node</li>
     *   <li>{@code PORT} — gRPC port (default 9090)</li>
     *   <li>{@code ENCRYPTION_KEY} — optional AES-256 key (hex); omitted when not set</li>
     *   <li>{@code DATA_DIR} — data directory inside the container (default /data)</li>
     *   <li>{@code RUNTIME} — always {@code finch}</li>
     * </ul>
     */
    private String buildUserData(String nodeId, int port, String encryptionKey, String dataDir) {
        StringBuilder sb = new StringBuilder();
        sb.append("NODE_ID=").append(nodeId).append('\n');
        sb.append("PORT=").append(port).append('\n');
        if (encryptionKey != null && !encryptionKey.isEmpty()) {
            sb.append("ENCRYPTION_KEY=").append(encryptionKey).append('\n');
        }
        sb.append("DATA_DIR=").append(dataDir != null ? dataDir : "/data").append('\n');
        sb.append("RUNTIME=finch");
        return sb.toString();
    }

    private String generateNodeId() {
        return "sn-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }
}

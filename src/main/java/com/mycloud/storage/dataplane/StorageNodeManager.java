package com.mycloud.storage.dataplane;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.storage.model.StorageNodeStatus;
import com.mycloud.storage.model.enums.NodeHealth;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class StorageNodeManager {

    private static final String STORAGE_NODE_SERVICE_ID = "storage-node";

    private final StorageNodeAdapterFactory adapterFactory;
    private final ServiceRegistry serviceRegistry;
    private final ConcurrentHashMap<String, NodeHandle> nodes = new ConcurrentHashMap<>();

    public StorageNodeManager(StorageNodeAdapterFactory adapterFactory,
                              ServiceRegistry serviceRegistry) {
        this.adapterFactory = Objects.requireNonNull(adapterFactory, "adapterFactory must not be null");
        this.serviceRegistry = Objects.requireNonNull(serviceRegistry, "serviceRegistry must not be null");
    }

    public StorageNodeInfo launchStorageNode(String availabilityZone, StorageNodeConfig config) {
        Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        StorageNodeConfig safeConfig = config == null ? new StorageNodeConfig("mock-storage-node", Map.of(), FailureMode.NONE) : config;
        String nodeId = "sn-" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
        StorageNodeAdapter adapter = adapterFactory.create(safeConfig);
        StorageNodeInfo info = new StorageNodeInfo(nodeId, availabilityZone, safeConfig);
        nodes.put(nodeId, new NodeHandle(info, adapter, System.currentTimeMillis()));
        serviceRegistry.register(new ServiceInstance(
                STORAGE_NODE_SERVICE_ID,
                nodeId,
                nodeId + ".storage.local",
                8443,
                "v1",
                "/health",
                Map.of("availabilityZone", availabilityZone, "nodeType", safeConfig.nodeType()),
                HealthStatus.HEALTHY
        ));
        return info;
    }

    public void terminateStorageNode(String nodeId) {
        nodes.remove(nodeId);
        serviceRegistry.deregister(STORAGE_NODE_SERVICE_ID, nodeId);
    }

    public StorageNodeStatus healthCheck(String nodeId) {
        NodeHandle handle = requireNode(nodeId);
        StorageNodeStatus status = statusFor(handle);
        if (status.health() != NodeHealth.HEALTHY) {
            serviceRegistry.deregister(STORAGE_NODE_SERVICE_ID, nodeId);
        }
        return status;
    }

    public StorageNodeInfo replaceUnhealthyNode(String nodeId) {
        NodeHandle handle = requireNode(nodeId);
        StorageNodeInfo replacement = launchStorageNode(handle.info.availabilityZone(), handle.info.config());
        terminateStorageNode(nodeId);
        return replacement;
    }

    public List<StorageNodeInfo> listStorageNodes(String availabilityZone) {
        return nodes.values().stream()
                .map(NodeHandle::info)
                .filter(info -> availabilityZone == null || availabilityZone.equals(info.availabilityZone()))
                .toList();
    }

    public StorageNodeAdapter getAdapter(String nodeId) {
        return requireNode(nodeId).adapter;
    }

    public StorageNodeAdapter ensureAdapter(String nodeId, String availabilityZone) {
        Objects.requireNonNull(nodeId, "nodeId must not be null");
        Objects.requireNonNull(availabilityZone, "availabilityZone must not be null");
        return nodes.computeIfAbsent(nodeId, ignored -> {
            StorageNodeConfig config = new StorageNodeConfig("mock-storage-node", Map.of(), FailureMode.NONE);
            StorageNodeInfo info = new StorageNodeInfo(nodeId, availabilityZone, config);
            StorageNodeAdapter adapter = adapterFactory.create(config);
            serviceRegistry.register(new ServiceInstance(
                    STORAGE_NODE_SERVICE_ID,
                    nodeId,
                    nodeId + ".storage.local",
                    8443,
                    "v1",
                    "/health",
                    Map.of("availabilityZone", availabilityZone, "nodeType", config.nodeType()),
                    HealthStatus.HEALTHY
            ));
            return new NodeHandle(info, adapter, System.currentTimeMillis());
        }).adapter;
    }

    public Map<String, StorageNodeInfo> getNodes() {
        return nodes.values().stream().collect(java.util.stream.Collectors.toUnmodifiableMap(
                handle -> handle.info.nodeId(),
                NodeHandle::info
        ));
    }

    private NodeHandle requireNode(String nodeId) {
        NodeHandle handle = nodes.get(nodeId);
        if (handle == null) {
            throw new IllegalArgumentException("Unknown storage node: " + nodeId);
        }
        return handle;
    }

    private StorageNodeStatus statusFor(NodeHandle handle) {
        if (handle.adapter instanceof MockStorageNodeAdapter mock) {
            return mock.snapshotStatus(handle.info.nodeId(), handle.info.availabilityZone());
        }
        return new StorageNodeStatus(
                handle.info.nodeId(),
                handle.info.availabilityZone(),
                NodeHealth.HEALTHY,
                0L,
                1L,
                0L,
                System.currentTimeMillis(),
                System.currentTimeMillis() - handle.startedAt
        );
    }

    private record NodeHandle(StorageNodeInfo info, StorageNodeAdapter adapter, long startedAt) {}
}

package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.grpc.AppendWalRequest;
import com.mycloud.dynamodb.storage.grpc.AttributeValueProto;
import com.mycloud.dynamodb.storage.grpc.DeleteItemRequest;
import com.mycloud.dynamodb.storage.grpc.GetItemRequest;
import com.mycloud.dynamodb.storage.grpc.GetItemResponse;
import com.mycloud.dynamodb.storage.grpc.GetStatusResponse;
import com.mycloud.dynamodb.storage.grpc.ItemResultProto;
import com.mycloud.dynamodb.storage.grpc.PutItemRequest;
import com.mycloud.dynamodb.storage.grpc.RangeScanRequest;
import com.mycloud.dynamodb.storage.grpc.RangeScanResponse;
import com.mycloud.dynamodb.storage.grpc.ReadWalRequest;
import com.mycloud.dynamodb.storage.grpc.ReadWalResponse;
import com.mycloud.dynamodb.storage.grpc.SortKeyRangeProto;
import com.mycloud.dynamodb.storage.grpc.StorageNodeServiceGrpc;
import com.mycloud.dynamodb.storage.grpc.StorageNodeStatusProto;
import com.mycloud.dynamodb.storage.grpc.WalEntryProto;
import com.google.protobuf.Empty;
import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import io.grpc.StatusRuntimeException;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;

/**
 * Production Adapter/Facade (GoF) that translates Java Control Plane calls
 * into gRPC calls to the C++ StorageNode service.
 *
 * <p>Manages a {@link ManagedChannel} to the configured host:port, creates a
 * {@link StorageNodeServiceGrpc.StorageNodeServiceBlockingStub} and applies a
 * configurable deadline (default 5 000 ms) to every RPC call.
 *
 * <p>{@link StatusRuntimeException} from the gRPC layer is caught and
 * re-thrown as a {@link RuntimeException} with a descriptive message so that
 * callers remain free of gRPC transport concerns.
 *
 * <p>Call {@link #shutdown()} when the adapter is no longer needed to release
 * the underlying channel resources.
 *
 * <p>Satisfies Requirements 7.1, 7.2, 7.3, 7.4, 7.5, 7.6, 7.7, NF-3.2.
 */
public class GrpcStorageNodeAdapter implements StorageNodeAdapter {

    private static final long DEFAULT_DEADLINE_MS = 5_000L;

    private final StorageNodeConfig config;
    private final ManagedChannel channel;
    private final StorageNodeServiceGrpc.StorageNodeServiceBlockingStub stub;
    private final long deadlineMs;

    /**
     * Creates an adapter with the default 5 000 ms deadline.
     *
     * @param config connection and identity details for the target StorageNode
     */
    public GrpcStorageNodeAdapter(StorageNodeConfig config) {
        this(config, DEFAULT_DEADLINE_MS);
    }

    /**
     * Creates an adapter with a custom deadline.
     *
     * @param config     connection and identity details for the target StorageNode
     * @param deadlineMs per-call deadline in milliseconds
     */
    public GrpcStorageNodeAdapter(StorageNodeConfig config, long deadlineMs) {
        this.config = config;
        this.deadlineMs = deadlineMs;
        this.channel = ManagedChannelBuilder
                .forAddress(config.getHost(), config.getPort())
                .usePlaintext()
                .build();
        this.stub = StorageNodeServiceGrpc.newBlockingStub(channel);
    }

    /**
     * Package-private constructor for testing: accepts a pre-built channel.
     * Allows in-process gRPC servers to be injected without a real TCP connection.
     *
     * @param config     connection and identity details
     * @param channel    pre-built channel (e.g. {@code InProcessChannelBuilder})
     * @param deadlineMs per-call deadline in milliseconds
     */
    GrpcStorageNodeAdapter(StorageNodeConfig config, ManagedChannel channel, long deadlineMs) {
        this.config = config;
        this.deadlineMs = deadlineMs;
        this.channel = channel;
        this.stub = StorageNodeServiceGrpc.newBlockingStub(channel);
    }

    /** Returns the configuration this adapter was created with. */
    public StorageNodeConfig getConfig() {
        return config;
    }

    /**
     * Closes the underlying {@link ManagedChannel}.
     * Should be called when the adapter is no longer needed.
     */
    public void shutdown() {
        channel.shutdown();
    }

    // -------------------------------------------------------------------------
    // WAL operations
    // -------------------------------------------------------------------------

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.AppendWAL}
     */
    @Override
    public void appendWAL(WALEntry entry) {
        AppendWalRequest request = AppendWalRequest.newBuilder()
                .setEntry(toProto(entry))
                .build();
        try {
            stubWithDeadline().appendWAL(request);
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "AppendWAL failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.ReadWAL}
     */
    @Override
    public WALEntry readWAL(long lsn) {
        ReadWalRequest request = ReadWalRequest.newBuilder()
                .setLsn(lsn)
                .build();
        try {
            ReadWalResponse response = stubWithDeadline().readWAL(request);
            return fromProto(response.getEntry());
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "ReadWAL failed for LSN " + lsn + " [" + e.getStatus().getCode() + "]: "
                            + e.getStatus().getDescription(), e);
        }
    }

    // -------------------------------------------------------------------------
    // B-Tree / item operations
    // -------------------------------------------------------------------------

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.PutItem}
     */
    @Override
    public void putItem(String partitionKey, String sortKey, Map<String, AttributeValue> item) {
        PutItemRequest.Builder builder = PutItemRequest.newBuilder()
                .setPartitionKey(partitionKey)
                .setSortKey(sortKey != null ? sortKey : "");
        if (item != null) {
            item.forEach((k, v) -> builder.putItem(k, toProto(v)));
        }
        try {
            stubWithDeadline().putItem(builder.build());
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "PutItem failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.GetItem}
     *
     * @return the item result, or {@code null} if the item does not exist
     */
    @Override
    public ItemResult getItem(String partitionKey, String sortKey) {
        GetItemRequest request = GetItemRequest.newBuilder()
                .setPartitionKey(partitionKey)
                .setSortKey(sortKey != null ? sortKey : "")
                .build();
        try {
            GetItemResponse response = stubWithDeadline().getItem(request);
            ItemResultProto proto = response.getResult();
            if (!proto.getFound()) {
                return null;
            }
            return fromProto(proto);
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "GetItem failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.DeleteItem}
     */
    @Override
    public void deleteItem(String partitionKey, String sortKey) {
        DeleteItemRequest request = DeleteItemRequest.newBuilder()
                .setPartitionKey(partitionKey)
                .setSortKey(sortKey != null ? sortKey : "")
                .build();
        try {
            stubWithDeadline().deleteItem(request);
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "DeleteItem failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.RangeScan}
     */
    @Override
    public List<ItemResult> rangeScan(String partitionKey, SortKeyRange range) {
        RangeScanRequest request = RangeScanRequest.newBuilder()
                .setPartitionKey(partitionKey)
                .setRange(toProto(range))
                .build();
        try {
            RangeScanResponse response = stubWithDeadline().rangeScan(request);
            return response.getResultsList().stream()
                    .map(GrpcStorageNodeAdapter::fromProto)
                    .collect(Collectors.toList());
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "RangeScan failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Status and checkpoint
    // -------------------------------------------------------------------------

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.GetStatus}
     */
    @Override
    public StorageNodeStatus getStatus() {
        try {
            GetStatusResponse response = stubWithDeadline().getStatus(Empty.getDefaultInstance());
            return fromProto(response.getStatus());
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "GetStatus failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    /**
     * {@inheritDoc}
     *
     * <p>gRPC: {@code StorageNodeService.Checkpoint}
     */
    @Override
    public void checkpoint() {
        try {
            stubWithDeadline().checkpoint(Empty.getDefaultInstance());
        } catch (StatusRuntimeException e) {
            throw new RuntimeException(
                    "Checkpoint failed [" + e.getStatus().getCode() + "]: " + e.getStatus().getDescription(), e);
        }
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private StorageNodeServiceGrpc.StorageNodeServiceBlockingStub stubWithDeadline() {
        return stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS);
    }

    // Java → Proto converters

    static WalEntryProto toProto(WALEntry entry) {
        WalEntryProto.Builder builder = WalEntryProto.newBuilder()
                .setLsn(entry.getLsn())
                .setPartitionId(entry.getPartitionId())
                .setOperationType(toProtoOperationType(entry.getOperationType()))
                .setPartitionKey(entry.getPartitionKey())
                .setSortKey(entry.getSortKey() != null ? entry.getSortKey() : "")
                .setTimestamp(entry.getTimestamp())
                .setChecksum(entry.getChecksum());
        entry.getItem().forEach((k, v) -> builder.putItem(k, toProto(v)));
        return builder.build();
    }

    static AttributeValueProto toProto(AttributeValue av) {
        return AttributeValueProto.newBuilder()
                .setType(toProtoAttributeType(av.getType()))
                .setValue(av.getValue().toString())
                .build();
    }

    static SortKeyRangeProto toProto(SortKeyRange range) {
        return SortKeyRangeProto.newBuilder()
                .setStartKey(range.getStartKey())
                .setEndKey(range.getEndKey() != null ? range.getEndKey() : "")
                .build();
    }

    // Proto → Java converters

    static WALEntry fromProto(WalEntryProto proto) {
        Map<String, AttributeValue> item = new HashMap<>();
        proto.getItemMap().forEach((k, v) -> item.put(k, fromProto(v)));
        String sortKey = proto.getSortKey().isEmpty() ? null : proto.getSortKey();
        return new WALEntry(
                proto.getLsn(),
                proto.getPartitionId(),
                fromProtoOperationType(proto.getOperationType()),
                proto.getPartitionKey(),
                sortKey,
                item,
                proto.getTimestamp(),
                proto.getChecksum());
    }

    static AttributeValue fromProto(AttributeValueProto proto) {
        return new AttributeValue(fromProtoAttributeType(proto.getType()), proto.getValue());
    }

    static ItemResult fromProto(ItemResultProto proto) {
        Map<String, AttributeValue> attributes = new HashMap<>();
        proto.getAttributesMap().forEach((k, v) -> attributes.put(k, fromProto(v)));
        String sortKey = proto.getSortKey().isEmpty() ? null : proto.getSortKey();
        return new ItemResult(proto.getPartitionKey(), sortKey, attributes);
    }

    static StorageNodeStatus fromProto(StorageNodeStatusProto proto) {
        return new StorageNodeStatus(
                proto.getNodeId(),
                proto.getAvailabilityZone(),
                fromProtoNodeHealth(proto.getHealth()),
                proto.getDiskUsageBytes(),
                proto.getWalSizeBytes(),
                proto.getLastCheckpointLsn(),
                proto.getUptimeMs());
    }

    // Enum mappings: Java → Proto

    private static com.mycloud.dynamodb.storage.grpc.OperationType toProtoOperationType(OperationType type) {
        switch (type) {
            case PUT_ITEM:    return com.mycloud.dynamodb.storage.grpc.OperationType.PUT_ITEM;
            case UPDATE_ITEM: return com.mycloud.dynamodb.storage.grpc.OperationType.UPDATE_ITEM;
            case DELETE_ITEM: return com.mycloud.dynamodb.storage.grpc.OperationType.DELETE_ITEM;
            default: throw new IllegalArgumentException("Unknown OperationType: " + type);
        }
    }

    private static com.mycloud.dynamodb.storage.grpc.AttributeType toProtoAttributeType(AttributeType type) {
        switch (type) {
            case STRING: return com.mycloud.dynamodb.storage.grpc.AttributeType.STRING;
            case NUMBER: return com.mycloud.dynamodb.storage.grpc.AttributeType.NUMBER;
            case BINARY: return com.mycloud.dynamodb.storage.grpc.AttributeType.BINARY;
            default: throw new IllegalArgumentException("Unknown AttributeType: " + type);
        }
    }

    // Enum mappings: Proto → Java (using getNumber() for container build compatibility)

    private static OperationType fromProtoOperationType(
            com.mycloud.dynamodb.storage.grpc.OperationType type) {
        switch (type.getNumber()) {
            case 1: return OperationType.PUT_ITEM;
            case 2: return OperationType.UPDATE_ITEM;
            case 3: return OperationType.DELETE_ITEM;
            default: throw new IllegalArgumentException("Unknown proto OperationType: " + type);
        }
    }

    private static AttributeType fromProtoAttributeType(
            com.mycloud.dynamodb.storage.grpc.AttributeType type) {
        switch (type.getNumber()) {
            case 1: return AttributeType.STRING;
            case 2: return AttributeType.NUMBER;
            case 3: return AttributeType.BINARY;
            default: throw new IllegalArgumentException("Unknown proto AttributeType: " + type);
        }
    }

    private static NodeHealth fromProtoNodeHealth(
            com.mycloud.dynamodb.storage.grpc.NodeHealth health) {
        switch (health.getNumber()) {
            case 1: return NodeHealth.HEALTHY;
            case 2: return NodeHealth.UNHEALTHY;
            case 3: return NodeHealth.STARTING;
            case 4: return NodeHealth.STOPPING;
            default: throw new IllegalArgumentException("Unknown proto NodeHealth: " + health);
        }
    }
}

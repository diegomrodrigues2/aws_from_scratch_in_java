package com.mycloud.dynamodb.storage;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.storage.grpc.AttributeValueProto;
import com.mycloud.dynamodb.storage.grpc.GetStatusResponse;
import com.mycloud.dynamodb.storage.grpc.StorageNodeServiceGrpc;
import com.mycloud.dynamodb.storage.grpc.WalEntryProto;
import com.google.protobuf.Empty;
import io.grpc.ManagedChannel;
import io.grpc.Server;
import io.grpc.Status;
import io.grpc.StatusRuntimeException;
import io.grpc.inprocess.InProcessChannelBuilder;
import io.grpc.inprocess.InProcessServerBuilder;
import io.grpc.stub.StreamObserver;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

import java.io.IOException;
import java.util.Collections;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Property-based tests for {@link GrpcStorageNodeAdapter}.
 *
 * <p>Property 14 — Round-trip Java↔Protobuf
 * <b>Validates: Requirements 1.5, 7.3, 7.6, 7.7, 7.8</b>
 *
 * <p>Property 15 — gRPC error translation → Java RuntimeException
 * <b>Validates: Requirements 7.4</b>
 */
class GrpcStorageNodeAdapterPropertyTest {

    // -------------------------------------------------------------------------
    // Property 14: Round-trip Java↔Protobuf
    // Validates: Requirements 1.5, 7.3, 7.6, 7.7, 7.8
    // -------------------------------------------------------------------------

    /**
     * For any valid WALEntry, toProto → fromProto must produce an equivalent entry.
     * The only semantic mapping is sortKey: null → "" → null.
     *
     * <b>Validates: Requirements 1.5, 7.3, 7.6, 7.7, 7.8</b>
     */
    @Property(tries = 100)
    void walEntryRoundTrip(@ForAll("validWalEntries") WALEntry entry) {
        WalEntryProto proto = GrpcStorageNodeAdapter.toProto(entry);
        WALEntry roundTripped = GrpcStorageNodeAdapter.fromProto(proto);

        assertEquals(entry.getLsn(), roundTripped.getLsn());
        assertEquals(entry.getPartitionId(), roundTripped.getPartitionId());
        assertEquals(entry.getOperationType(), roundTripped.getOperationType());
        assertEquals(entry.getPartitionKey(), roundTripped.getPartitionKey());
        // sortKey: null → "" → null (documented semantic mapping)
        assertEquals(entry.getSortKey(), roundTripped.getSortKey());
        assertEquals(entry.getTimestamp(), roundTripped.getTimestamp());
    }

    /**
     * For any valid AttributeValue, toProto → fromProto must preserve type and value.
     *
     * <b>Validates: Requirements 1.5, 7.3, 7.6, 7.7, 7.8</b>
     */
    @Property(tries = 100)
    void attributeValueRoundTrip(@ForAll("validAttributeValues") AttributeValue av) {
        AttributeValueProto proto = GrpcStorageNodeAdapter.toProto(av);
        AttributeValue roundTripped = GrpcStorageNodeAdapter.fromProto(proto);

        assertEquals(av.getType(), roundTripped.getType());
        assertEquals(av.getValue().toString(), roundTripped.getValue().toString());
    }

    // -------------------------------------------------------------------------
    // Property 15: gRPC error translation → Java RuntimeException
    // Validates: Requirements 7.4
    // -------------------------------------------------------------------------

    /**
     * For any gRPC status code returned by the server, the adapter must throw a
     * {@link RuntimeException} (never a {@link StatusRuntimeException}) whose message
     * contains the status code name.
     *
     * <p>Uses an in-process gRPC server so no real network is required.
     *
     * <b>Validates: Requirements 7.4</b>
     */
    @Property(tries = 20)
    void grpcErrorTranslation(@ForAll("grpcStatusCodes") Status.Code code) throws IOException {
        String serverName = "test-" + UUID.randomUUID();

        Server server = InProcessServerBuilder
                .forName(serverName)
                .directExecutor()
                .addService(new AlwaysFailingService(code))
                .build()
                .start();

        ManagedChannel channel = InProcessChannelBuilder
                .forName(serverName)
                .directExecutor()
                .build();

        StorageNodeConfig config = StorageNodeConfig.builder()
                .nodeId("test-node")
                .host(serverName)
                .port(0)
                .build();

        GrpcStorageNodeAdapter adapter = new GrpcStorageNodeAdapter(config, channel, 5_000L);

        try {
            RuntimeException thrown = assertThrows(RuntimeException.class, adapter::getStatus);
            assertFalse(thrown instanceof StatusRuntimeException,
                    "adapter must not leak StatusRuntimeException to callers");
            assertTrue(thrown.getMessage().contains(code.name()),
                    "message should contain status code name but was: " + thrown.getMessage());
        } finally {
            adapter.shutdown();
            server.shutdownNow();
        }
    }

    // -------------------------------------------------------------------------
    // Providers
    // -------------------------------------------------------------------------

    @Provide
    Arbitrary<WALEntry> validWalEntries() {
        Arbitrary<Long> lsn = Arbitraries.longs().greaterOrEqual(1L);
        Arbitrary<String> partitionId = printableAscii(1, 64);
        Arbitrary<OperationType> opType = Arbitraries.of(
                OperationType.PUT_ITEM, OperationType.UPDATE_ITEM, OperationType.DELETE_ITEM);
        Arbitrary<String> partitionKey = printableAscii(1, 64);
        Arbitrary<String> sortKeyOrNull = Arbitraries.oneOf(
                Arbitraries.just(null),
                printableAscii(1, 64));
        Arbitrary<Long> timestamp = Arbitraries.longs().greaterOrEqual(1L);

        return Combinators.combine(lsn, partitionId, opType, partitionKey, sortKeyOrNull, timestamp)
                .as((l, pid, op, pk, sk, ts) ->
                        new WALEntry(l, pid, op, pk, sk, Collections.emptyMap(), ts, ""));
    }

    @Provide
    Arbitrary<AttributeValue> validAttributeValues() {
        Arbitrary<AttributeType> type = Arbitraries.of(
                AttributeType.STRING, AttributeType.NUMBER, AttributeType.BINARY);
        Arbitrary<String> value = printableAscii(1, 128);
        return Combinators.combine(type, value).as(AttributeValue::new);
    }

    @Provide
    Arbitrary<Status.Code> grpcStatusCodes() {
        return Arbitraries.of(
                Status.Code.NOT_FOUND,
                Status.Code.UNAVAILABLE,
                Status.Code.INTERNAL,
                Status.Code.DATA_LOSS,
                Status.Code.DEADLINE_EXCEEDED);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static Arbitrary<String> printableAscii(int min, int max) {
        return Arbitraries.strings()
                .withCharRange(' ', '~')
                .ofMinLength(min)
                .ofMaxLength(max);
    }

    // assertTrue is not statically imported — use the JUnit 5 one
    private static void assertTrue(boolean condition, String message) {
        org.junit.jupiter.api.Assertions.assertTrue(condition, message);
    }

    // -------------------------------------------------------------------------
    // Test double
    // -------------------------------------------------------------------------

    /** In-process service that always rejects every RPC with the given status code. */
    private static class AlwaysFailingService
            extends StorageNodeServiceGrpc.StorageNodeServiceImplBase {

        private final Status.Code code;

        AlwaysFailingService(Status.Code code) {
            this.code = code;
        }

        @Override
        public void getStatus(Empty request, StreamObserver<GetStatusResponse> observer) {
            observer.onError(
                    new StatusRuntimeException(
                            Status.fromCode(code).withDescription(code.name())));
        }
    }
}

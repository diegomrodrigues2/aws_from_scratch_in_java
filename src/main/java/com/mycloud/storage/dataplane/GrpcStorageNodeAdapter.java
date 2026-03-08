package com.mycloud.storage.dataplane;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;

/**
 * Production stub that will eventually bridge the Java control plane to the C++ storage node over gRPC.
 */
public final class GrpcStorageNodeAdapter implements StorageNodeAdapter {
    @Override
    public WritePayloadResult writePayload(String manifestId, byte[] payload, ChecksumAlgorithm algorithm, String expectedChecksum) {
        throw new UnsupportedOperationException("gRPC storage adapter is not wired in this in-memory build");
    }

    @Override
    public byte[] readPayload(String manifestId) {
        throw new UnsupportedOperationException("gRPC storage adapter is not wired in this in-memory build");
    }

    @Override
    public byte[] readPayloadRange(String manifestId, long offset, long length) {
        throw new UnsupportedOperationException("gRPC storage adapter is not wired in this in-memory build");
    }

    @Override
    public void deletePayload(String manifestId) {
        throw new UnsupportedOperationException("gRPC storage adapter is not wired in this in-memory build");
    }

    @Override
    public PayloadStatus getPayloadStatus(String manifestId) {
        throw new UnsupportedOperationException("gRPC storage adapter is not wired in this in-memory build");
    }

    @Override
    public boolean verifyIntegrity(String manifestId) {
        throw new UnsupportedOperationException("gRPC storage adapter is not wired in this in-memory build");
    }
}

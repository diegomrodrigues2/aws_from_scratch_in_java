package com.mycloud.storage.dataplane.manifest;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;

import java.util.List;
import java.util.Objects;

public record Manifest(
        String manifestId,
        List<String> chunkIds,
        long sizeBytes,
        ChecksumAlgorithm checksumAlgorithm,
        String checksumValue,
        long createdAt
) {
    public Manifest {
        Objects.requireNonNull(manifestId, "manifestId must not be null");
        chunkIds = chunkIds == null ? List.of() : List.copyOf(chunkIds);
    }
}

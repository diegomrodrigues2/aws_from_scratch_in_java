package com.mycloud.storage.dataplane.manifest;

import com.mycloud.storage.model.enums.ChecksumAlgorithm;

import java.util.ArrayList;
import java.util.List;

public final class ManifestBuilder {

    private String manifestId;
    private final List<String> chunkIds = new ArrayList<>();
    private long sizeBytes;
    private ChecksumAlgorithm checksumAlgorithm;
    private String checksumValue;
    private long createdAt;

    public ManifestBuilder manifestId(String manifestId) {
        this.manifestId = manifestId;
        return this;
    }

    public ManifestBuilder addChunk(String chunkId) {
        this.chunkIds.add(chunkId);
        return this;
    }

    public ManifestBuilder sizeBytes(long sizeBytes) {
        this.sizeBytes = sizeBytes;
        return this;
    }

    public ManifestBuilder checksum(ChecksumAlgorithm checksumAlgorithm, String checksumValue) {
        this.checksumAlgorithm = checksumAlgorithm;
        this.checksumValue = checksumValue;
        return this;
    }

    public ManifestBuilder createdAt(long createdAt) {
        this.createdAt = createdAt;
        return this;
    }

    public Manifest build() {
        return new Manifest(manifestId, chunkIds, sizeBytes, checksumAlgorithm, checksumValue, createdAt);
    }
}

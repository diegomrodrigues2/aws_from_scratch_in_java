package com.mycloud.storage.api;

import com.mycloud.storage.model.VersioningConfig;

import java.util.Objects;

public record GetBucketVersioningResult(VersioningConfig config) {
    public GetBucketVersioningResult {
        Objects.requireNonNull(config, "config must not be null");
    }
}

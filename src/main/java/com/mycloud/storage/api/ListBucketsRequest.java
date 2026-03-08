package com.mycloud.storage.api;

import java.util.Objects;

public record ListBucketsRequest(String tenantId) {
    public ListBucketsRequest {
        Objects.requireNonNull(tenantId, "tenantId must not be null");
    }
}

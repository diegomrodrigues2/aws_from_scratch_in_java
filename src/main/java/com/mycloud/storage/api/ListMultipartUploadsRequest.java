package com.mycloud.storage.api;

import java.util.Objects;

public record ListMultipartUploadsRequest(String bucketName) {
    public ListMultipartUploadsRequest {
        Objects.requireNonNull(bucketName, "bucketName must not be null");
    }
}

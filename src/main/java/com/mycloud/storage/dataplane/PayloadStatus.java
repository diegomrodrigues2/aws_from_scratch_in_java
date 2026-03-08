package com.mycloud.storage.dataplane;

public record PayloadStatus(
        String manifestId,
        boolean exists,
        long sizeBytes,
        String checksumValue
) {}

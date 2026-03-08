package com.mycloud.storage.dataplane;

public record WritePayloadResult(
        String manifestId,
        String etag,
        String checksumValue,
        long sizeBytes
) {}

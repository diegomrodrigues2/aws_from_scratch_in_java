package com.mycloud.storage.api;

import com.mycloud.storage.model.MultipartPart;

import java.util.List;
import java.util.Objects;

public record ListPartsResult(
        String uploadId,
        List<MultipartPart> parts
) {
    public ListPartsResult {
        Objects.requireNonNull(uploadId, "uploadId must not be null");
        parts = parts == null ? List.of() : List.copyOf(parts);
    }
}

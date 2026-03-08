package com.mycloud.storage.api;

import java.util.List;

public record DeleteObjectsResult(
        List<DeleteObjectResult> deleted,
        List<String> errors
) {
    public DeleteObjectsResult {
        deleted = deleted == null ? List.of() : List.copyOf(deleted);
        errors = errors == null ? List.of() : List.copyOf(errors);
    }
}

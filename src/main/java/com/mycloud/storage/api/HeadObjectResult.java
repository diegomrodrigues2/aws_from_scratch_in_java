package com.mycloud.storage.api;

import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;

import java.util.Objects;

public record HeadObjectResult(
        ObjectHead head,
        ObjectVersion version
) {
    public HeadObjectResult {
        Objects.requireNonNull(head, "head must not be null");
    }
}

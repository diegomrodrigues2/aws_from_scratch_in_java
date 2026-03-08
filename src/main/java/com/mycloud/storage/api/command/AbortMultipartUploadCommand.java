package com.mycloud.storage.api.command;

import com.mycloud.storage.api.AbortMultipartUploadRequest;
import com.mycloud.storage.api.AbortMultipartUploadResult;
import com.mycloud.storage.metadata.MultipartService;

import java.util.Objects;

public final class AbortMultipartUploadCommand extends StorageCommandAdapter<AbortMultipartUploadResult> {

    private final AbortMultipartUploadRequest request;
    private final MultipartService multipartService;

    public AbortMultipartUploadCommand(AbortMultipartUploadRequest request, MultipartService multipartService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
    }

    @Override
    public String operationName() {
        return "AbortMultipartUpload";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public String objectKey() {
        return request.objectKey();
    }

    @Override
    public boolean isWriteOperation() {
        return true;
    }

    @Override
    public AbortMultipartUploadResult execute() {
        multipartService.abortMultipartUpload(request);
        return new AbortMultipartUploadResult(request.bucketName(), request.objectKey(), request.uploadId(), true);
    }
}

package com.mycloud.storage.api.command;

import com.mycloud.storage.api.CompleteMultipartUploadRequest;
import com.mycloud.storage.api.CompleteMultipartUploadResult;
import com.mycloud.storage.metadata.MultipartService;

import java.util.Objects;

public final class CompleteMultipartUploadCommand extends StorageCommandAdapter<CompleteMultipartUploadResult> {

    private final CompleteMultipartUploadRequest request;
    private final MultipartService multipartService;

    public CompleteMultipartUploadCommand(CompleteMultipartUploadRequest request, MultipartService multipartService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
    }

    @Override
    public String operationName() {
        return "CompleteMultipartUpload";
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
    public CompleteMultipartUploadResult execute() {
        return multipartService.completeMultipartUpload(request);
    }
}

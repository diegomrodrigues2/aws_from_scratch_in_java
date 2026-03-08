package com.mycloud.storage.api.command;

import com.mycloud.storage.api.UploadPartRequest;
import com.mycloud.storage.api.UploadPartResult;
import com.mycloud.storage.metadata.MultipartService;

import java.util.Objects;

public final class UploadPartCommand extends StorageCommandAdapter<UploadPartResult> {

    private final UploadPartRequest request;
    private final MultipartService multipartService;

    public UploadPartCommand(UploadPartRequest request, MultipartService multipartService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
    }

    @Override
    public String operationName() {
        return "UploadPart";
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
    public UploadPartResult execute() {
        return multipartService.uploadPart(request);
    }
}

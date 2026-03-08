package com.mycloud.storage.api.command;

import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.api.CreateMultipartUploadResult;
import com.mycloud.storage.metadata.MultipartService;

import java.util.Objects;

public final class CreateMultipartUploadCommand implements StorageCommand<CreateMultipartUploadResult> {

    private final CreateMultipartUploadRequest request;
    private final MultipartService multipartService;

    public CreateMultipartUploadCommand(CreateMultipartUploadRequest request, MultipartService multipartService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
    }

    @Override
    public String operationName() {
        return "CreateMultipartUpload";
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
    public CreateMultipartUploadResult execute() {
        return multipartService.createMultipartUpload(request);
    }
}

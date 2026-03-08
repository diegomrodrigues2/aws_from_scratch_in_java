package com.mycloud.storage.api.command;

import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.PutObjectResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class PutObjectCommand extends AbstractPartitionBoundCommand<PutObjectResult> {

    private final PutObjectRequest request;
    private final ObjectOperationService objectOperationService;

    public PutObjectCommand(PutObjectRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "PutObject";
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
    public PutObjectResult execute() {
        return objectOperationService.putObject(request, requirePartitionContext());
    }
}

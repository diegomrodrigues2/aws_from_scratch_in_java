package com.mycloud.storage.api.command;

import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.DeleteObjectResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class DeleteObjectCommand extends AbstractPartitionBoundCommand<DeleteObjectResult> {

    private final DeleteObjectRequest request;
    private final ObjectOperationService objectOperationService;

    public DeleteObjectCommand(DeleteObjectRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "DeleteObject";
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
    public DeleteObjectResult execute() {
        return objectOperationService.deleteObject(request, requirePartitionContext());
    }
}

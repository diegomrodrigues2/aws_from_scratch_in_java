package com.mycloud.storage.api.command;

import com.mycloud.storage.api.DeleteObjectsRequest;
import com.mycloud.storage.api.DeleteObjectsResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class DeleteObjectsCommand extends AbstractPartitionBoundCommand<DeleteObjectsResult> {

    private final DeleteObjectsRequest request;
    private final ObjectOperationService objectOperationService;

    public DeleteObjectsCommand(DeleteObjectsRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "DeleteObjects";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public String objectKey() {
        return request.objects().isEmpty() ? null : request.objects().get(0).objectKey();
    }

    @Override
    public boolean isWriteOperation() {
        return true;
    }

    @Override
    public DeleteObjectsResult execute() {
        return objectOperationService.deleteObjects(request, requirePartitionContext());
    }
}

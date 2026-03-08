package com.mycloud.storage.api.command;

import com.mycloud.storage.api.CopyObjectRequest;
import com.mycloud.storage.api.CopyObjectResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class CopyObjectCommand extends AbstractPartitionBoundCommand<CopyObjectResult> {

    private final CopyObjectRequest request;
    private final ObjectOperationService objectOperationService;

    public CopyObjectCommand(CopyObjectRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "CopyObject";
    }

    @Override
    public String bucketName() {
        return request.destinationBucketName();
    }

    @Override
    public String objectKey() {
        return request.destinationKey();
    }

    @Override
    public boolean isWriteOperation() {
        return true;
    }

    @Override
    public CopyObjectResult execute() {
        return objectOperationService.copyObject(request, requirePartitionContext());
    }
}

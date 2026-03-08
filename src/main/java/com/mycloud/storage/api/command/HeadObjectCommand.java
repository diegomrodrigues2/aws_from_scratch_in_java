package com.mycloud.storage.api.command;

import com.mycloud.storage.api.HeadObjectRequest;
import com.mycloud.storage.api.HeadObjectResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class HeadObjectCommand extends AbstractPartitionBoundCommand<HeadObjectResult> {

    private final HeadObjectRequest request;
    private final ObjectOperationService objectOperationService;

    public HeadObjectCommand(HeadObjectRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "HeadObject";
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
    public HeadObjectResult execute() {
        return objectOperationService.headObject(request, requirePartitionContext());
    }
}

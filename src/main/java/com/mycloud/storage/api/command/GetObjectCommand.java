package com.mycloud.storage.api.command;

import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.GetObjectResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class GetObjectCommand extends AbstractPartitionBoundCommand<GetObjectResult> {

    private final GetObjectRequest request;
    private final ObjectOperationService objectOperationService;

    public GetObjectCommand(GetObjectRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "GetObject";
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
    public GetObjectResult execute() {
        return objectOperationService.getObject(request, requirePartitionContext());
    }
}

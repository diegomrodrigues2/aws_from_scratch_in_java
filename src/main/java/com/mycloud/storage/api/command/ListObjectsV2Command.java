package com.mycloud.storage.api.command;

import com.mycloud.storage.metadata.ObjectOperationService;
import com.mycloud.storage.model.ListObjectsV2Response;

import java.util.Objects;

public final class ListObjectsV2Command implements StorageCommand<ListObjectsV2Response> {

    private final com.mycloud.storage.api.ListObjectsV2Command request;
    private final ObjectOperationService objectOperationService;

    public ListObjectsV2Command(com.mycloud.storage.api.ListObjectsV2Command request,
                                ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "ListObjectsV2";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public ListObjectsV2Response execute() {
        return objectOperationService.listObjectsV2(
                request.bucketName(),
                request.prefix(),
                request.delimiter(),
                request.maxKeys(),
                request.continuationToken()
        );
    }
}

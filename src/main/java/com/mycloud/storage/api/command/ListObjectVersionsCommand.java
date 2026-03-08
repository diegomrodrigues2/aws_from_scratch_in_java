package com.mycloud.storage.api.command;

import com.mycloud.storage.api.ListObjectVersionsRequest;
import com.mycloud.storage.api.ListObjectVersionsResult;
import com.mycloud.storage.metadata.ObjectOperationService;

import java.util.Objects;

public final class ListObjectVersionsCommand implements StorageCommand<ListObjectVersionsResult> {

    private final ListObjectVersionsRequest request;
    private final ObjectOperationService objectOperationService;

    public ListObjectVersionsCommand(ListObjectVersionsRequest request, ObjectOperationService objectOperationService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
    }

    @Override
    public String operationName() {
        return "ListObjectVersions";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public ListObjectVersionsResult execute() {
        return objectOperationService.listObjectVersions(request);
    }
}

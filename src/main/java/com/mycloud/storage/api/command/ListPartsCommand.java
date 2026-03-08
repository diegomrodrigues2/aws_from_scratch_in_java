package com.mycloud.storage.api.command;

import com.mycloud.storage.api.ListPartsRequest;
import com.mycloud.storage.api.ListPartsResult;
import com.mycloud.storage.metadata.MultipartService;

import java.util.Objects;

public final class ListPartsCommand extends StorageCommandAdapter<ListPartsResult> {

    private final ListPartsRequest request;
    private final MultipartService multipartService;

    public ListPartsCommand(ListPartsRequest request, MultipartService multipartService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
    }

    @Override
    public String operationName() {
        return "ListParts";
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
    public ListPartsResult execute() {
        return multipartService.listParts(request);
    }
}

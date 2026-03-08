package com.mycloud.storage.api.command;

import com.mycloud.storage.api.ListMultipartUploadsRequest;
import com.mycloud.storage.api.ListMultipartUploadsResult;
import com.mycloud.storage.metadata.MultipartService;

import java.util.Objects;

public final class ListMultipartUploadsCommand extends StorageCommandAdapter<ListMultipartUploadsResult> {

    private final ListMultipartUploadsRequest request;
    private final MultipartService multipartService;

    public ListMultipartUploadsCommand(ListMultipartUploadsRequest request, MultipartService multipartService) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
    }

    @Override
    public String operationName() {
        return "ListMultipartUploads";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public ListMultipartUploadsResult execute() {
        return multipartService.listMultipartUploads(request);
    }
}

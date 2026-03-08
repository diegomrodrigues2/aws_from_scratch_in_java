package com.mycloud.storage.api.command;

import com.mycloud.storage.api.ListBucketsRequest;
import com.mycloud.storage.api.ListBucketsResult;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class ListBucketsCommand implements StorageCommand<ListBucketsResult> {

    private final ListBucketsRequest request;
    private final BucketDirectory bucketDirectory;

    public ListBucketsCommand(ListBucketsRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "ListBuckets";
    }

    @Override
    public String bucketName() {
        return "";
    }

    @Override
    public ListBucketsResult execute() {
        return new ListBucketsResult(bucketDirectory.listBuckets(request.tenantId()));
    }
}

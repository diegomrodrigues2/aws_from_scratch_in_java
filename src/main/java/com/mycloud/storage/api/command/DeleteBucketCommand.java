package com.mycloud.storage.api.command;

import com.mycloud.storage.api.DeleteBucketRequest;
import com.mycloud.storage.api.DeleteBucketResult;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class DeleteBucketCommand implements StorageCommand<DeleteBucketResult> {

    private final DeleteBucketRequest request;
    private final BucketDirectory bucketDirectory;

    public DeleteBucketCommand(DeleteBucketRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "DeleteBucket";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public boolean isWriteOperation() {
        return true;
    }

    @Override
    public DeleteBucketResult execute() {
        bucketDirectory.deleteBucket(request.bucketName(), request.tenantId());
        return new DeleteBucketResult(request.bucketName(), true);
    }
}

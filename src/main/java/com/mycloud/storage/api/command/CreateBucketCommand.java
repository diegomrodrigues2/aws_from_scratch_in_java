package com.mycloud.storage.api.command;

import com.mycloud.storage.api.CreateBucketRequest;
import com.mycloud.storage.api.CreateBucketResult;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.model.BucketDirectoryEntry;

import java.util.Objects;

public final class CreateBucketCommand implements StorageCommand<CreateBucketResult> {

    private final CreateBucketRequest request;
    private final BucketDirectory bucketDirectory;

    public CreateBucketCommand(CreateBucketRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "CreateBucket";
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
    public CreateBucketResult execute() {
        BucketDirectoryEntry entry = bucketDirectory.createBucket(request);
        return new CreateBucketResult(entry.bucketName(), entry.bucketId(), entry.status());
    }
}

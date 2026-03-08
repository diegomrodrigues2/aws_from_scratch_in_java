package com.mycloud.storage.api.command;

import com.mycloud.storage.api.PutBucketLifecycleRequest;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class PutBucketLifecycleCommand implements StorageCommand<Void> {

    private final PutBucketLifecycleRequest request;
    private final BucketDirectory bucketDirectory;

    public PutBucketLifecycleCommand(PutBucketLifecycleRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "PutBucketLifecycle";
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
    public Void execute() {
        bucketDirectory.putBucketLifecycleConfiguration(request.bucketName(), request.rules());
        return null;
    }
}

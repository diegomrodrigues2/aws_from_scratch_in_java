package com.mycloud.storage.api.command;

import com.mycloud.storage.api.PutBucketVersioningRequest;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class PutBucketVersioningCommand implements StorageCommand<Void> {

    private final PutBucketVersioningRequest request;
    private final BucketDirectory bucketDirectory;

    public PutBucketVersioningCommand(PutBucketVersioningRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "PutBucketVersioning";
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
        bucketDirectory.putBucketVersioning(request.bucketName(), request.state());
        return null;
    }
}

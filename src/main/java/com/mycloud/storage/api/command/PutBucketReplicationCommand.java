package com.mycloud.storage.api.command;

import com.mycloud.storage.api.PutBucketReplicationRequest;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class PutBucketReplicationCommand implements StorageCommand<Void> {

    private final PutBucketReplicationRequest request;
    private final BucketDirectory bucketDirectory;

    public PutBucketReplicationCommand(PutBucketReplicationRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "PutBucketReplication";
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
        bucketDirectory.putBucketReplication(request.bucketName(), request.rules());
        return null;
    }
}

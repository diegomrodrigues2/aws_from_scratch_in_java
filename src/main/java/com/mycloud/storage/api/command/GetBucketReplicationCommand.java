package com.mycloud.storage.api.command;

import com.mycloud.storage.api.GetBucketReplicationRequest;
import com.mycloud.storage.api.GetBucketReplicationResult;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class GetBucketReplicationCommand implements StorageCommand<GetBucketReplicationResult> {

    private final GetBucketReplicationRequest request;
    private final BucketDirectory bucketDirectory;

    public GetBucketReplicationCommand(GetBucketReplicationRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "GetBucketReplication";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public GetBucketReplicationResult execute() {
        return new GetBucketReplicationResult(request.bucketName(), bucketDirectory.getBucketReplication(request.bucketName()));
    }
}

package com.mycloud.storage.api.command;

import com.mycloud.storage.api.GetBucketVersioningRequest;
import com.mycloud.storage.api.GetBucketVersioningResult;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class GetBucketVersioningCommand implements StorageCommand<GetBucketVersioningResult> {

    private final GetBucketVersioningRequest request;
    private final BucketDirectory bucketDirectory;

    public GetBucketVersioningCommand(GetBucketVersioningRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "GetBucketVersioning";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public GetBucketVersioningResult execute() {
        return new GetBucketVersioningResult(bucketDirectory.getBucketVersioning(request.bucketName()));
    }
}

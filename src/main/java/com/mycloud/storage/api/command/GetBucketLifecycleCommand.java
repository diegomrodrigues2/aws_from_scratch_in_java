package com.mycloud.storage.api.command;

import com.mycloud.storage.api.GetBucketLifecycleRequest;
import com.mycloud.storage.api.GetBucketLifecycleResult;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class GetBucketLifecycleCommand implements StorageCommand<GetBucketLifecycleResult> {

    private final GetBucketLifecycleRequest request;
    private final BucketDirectory bucketDirectory;

    public GetBucketLifecycleCommand(GetBucketLifecycleRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "GetBucketLifecycle";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public GetBucketLifecycleResult execute() {
        return new GetBucketLifecycleResult(request.bucketName(), bucketDirectory.getBucketLifecycleConfiguration(request.bucketName()));
    }
}

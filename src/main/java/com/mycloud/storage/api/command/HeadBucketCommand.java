package com.mycloud.storage.api.command;

import com.mycloud.storage.api.HeadBucketRequest;
import com.mycloud.storage.api.HeadBucketResult;
import com.mycloud.storage.controlplane.BucketDirectory;

import java.util.Objects;

public final class HeadBucketCommand implements StorageCommand<HeadBucketResult> {

    private final HeadBucketRequest request;
    private final BucketDirectory bucketDirectory;

    public HeadBucketCommand(HeadBucketRequest request, BucketDirectory bucketDirectory) {
        this.request = Objects.requireNonNull(request, "request must not be null");
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
    }

    @Override
    public String operationName() {
        return "HeadBucket";
    }

    @Override
    public String bucketName() {
        return request.bucketName();
    }

    @Override
    public HeadBucketResult execute() {
        return new HeadBucketResult(bucketDirectory.headBucket(request.bucketName()));
    }
}

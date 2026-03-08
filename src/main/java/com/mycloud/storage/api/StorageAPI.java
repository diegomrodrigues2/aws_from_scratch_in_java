package com.mycloud.storage.api;

import com.mycloud.observability.MetricsCollector;
import com.mycloud.storage.api.command.AbortMultipartUploadCommand;
import com.mycloud.storage.api.command.CompleteMultipartUploadCommand;
import com.mycloud.storage.api.command.CopyObjectCommand;
import com.mycloud.storage.api.command.CreateBucketCommand;
import com.mycloud.storage.api.command.CreateMultipartUploadCommand;
import com.mycloud.storage.api.command.DeleteBucketCommand;
import com.mycloud.storage.api.command.DeleteObjectCommand;
import com.mycloud.storage.api.command.DeleteObjectsCommand;
import com.mycloud.storage.api.command.GetBucketLifecycleCommand;
import com.mycloud.storage.api.command.GetBucketReplicationCommand;
import com.mycloud.storage.api.command.GetBucketVersioningCommand;
import com.mycloud.storage.api.command.GetObjectCommand;
import com.mycloud.storage.api.command.HeadBucketCommand;
import com.mycloud.storage.api.command.HeadObjectCommand;
import com.mycloud.storage.api.command.ListBucketsCommand;
import com.mycloud.storage.api.command.ListMultipartUploadsCommand;
import com.mycloud.storage.api.command.ListObjectVersionsCommand;
import com.mycloud.storage.api.command.ListPartsCommand;
import com.mycloud.storage.api.command.PutBucketLifecycleCommand;
import com.mycloud.storage.api.command.PutBucketReplicationCommand;
import com.mycloud.storage.api.command.PutBucketVersioningCommand;
import com.mycloud.storage.api.command.PutObjectCommand;
import com.mycloud.storage.api.command.StorageCommand;
import com.mycloud.storage.api.command.UploadPartCommand;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.metadata.MultipartService;
import com.mycloud.storage.metadata.ObjectOperationService;
import com.mycloud.storage.routing.OperationResult;
import com.mycloud.storage.routing.RequestRouter;

import java.util.Objects;

public final class StorageAPI {

    private final BucketDirectory bucketDirectory;
    private final ObjectOperationService objectOperationService;
    private final MultipartService multipartService;
    private final RequestRouter requestRouter;
    private final MetricsCollector metricsCollector;

    public StorageAPI(BucketDirectory bucketDirectory,
                      ObjectOperationService objectOperationService,
                      MultipartService multipartService,
                      RequestRouter requestRouter,
                      MetricsCollector metricsCollector) {
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
        this.multipartService = Objects.requireNonNull(multipartService, "multipartService must not be null");
        this.requestRouter = Objects.requireNonNull(requestRouter, "requestRouter must not be null");
        this.metricsCollector = metricsCollector;
    }

    public CreateBucketResult createBucket(CreateBucketRequest request) {
        return execute(new CreateBucketCommand(request, bucketDirectory));
    }

    public HeadBucketResult headBucket(HeadBucketRequest request) {
        return execute(new HeadBucketCommand(request, bucketDirectory));
    }

    public DeleteBucketResult deleteBucket(DeleteBucketRequest request) {
        return execute(new DeleteBucketCommand(request, bucketDirectory));
    }

    public ListBucketsResult listBuckets(ListBucketsRequest request) {
        return execute(new ListBucketsCommand(request, bucketDirectory));
    }

    public void putBucketVersioning(PutBucketVersioningRequest request) {
        execute(new PutBucketVersioningCommand(request, bucketDirectory));
    }

    public GetBucketVersioningResult getBucketVersioning(GetBucketVersioningRequest request) {
        return execute(new GetBucketVersioningCommand(request, bucketDirectory));
    }

    public void putBucketLifecycleConfiguration(PutBucketLifecycleRequest request) {
        execute(new PutBucketLifecycleCommand(request, bucketDirectory));
    }

    public GetBucketLifecycleResult getBucketLifecycleConfiguration(GetBucketLifecycleRequest request) {
        return execute(new GetBucketLifecycleCommand(request, bucketDirectory));
    }

    public void putBucketReplication(PutBucketReplicationRequest request) {
        execute(new PutBucketReplicationCommand(request, bucketDirectory));
    }

    public GetBucketReplicationResult getBucketReplication(GetBucketReplicationRequest request) {
        return execute(new GetBucketReplicationCommand(request, bucketDirectory));
    }

    public PutObjectResult putObject(PutObjectRequest request) {
        return route(new PutObjectCommand(request, objectOperationService));
    }

    public GetObjectResult getObject(GetObjectRequest request) {
        return route(new GetObjectCommand(request, objectOperationService));
    }

    public HeadObjectResult headObject(HeadObjectRequest request) {
        return route(new HeadObjectCommand(request, objectOperationService));
    }

    public DeleteObjectResult deleteObject(DeleteObjectRequest request) {
        return route(new DeleteObjectCommand(request, objectOperationService));
    }

    public DeleteObjectsResult deleteObjects(DeleteObjectsRequest request) {
        return route(new DeleteObjectsCommand(request, objectOperationService));
    }

    public CopyObjectResult copyObject(CopyObjectRequest request) {
        return route(new CopyObjectCommand(request, objectOperationService));
    }

    public com.mycloud.storage.model.ListObjectsV2Response listObjectsV2(ListObjectsV2Command request) {
        com.mycloud.storage.api.command.ListObjectsV2Command command =
                new com.mycloud.storage.api.command.ListObjectsV2Command(request, objectOperationService);
        return requestRouter.routeList(request, ignored -> command.execute());
    }

    public ListObjectVersionsResult listObjectVersions(ListObjectVersionsRequest request) {
        return execute(new ListObjectVersionsCommand(request, objectOperationService));
    }

    public CreateMultipartUploadResult createMultipartUpload(CreateMultipartUploadRequest request) {
        return execute(new CreateMultipartUploadCommand(request, multipartService));
    }

    public UploadPartResult uploadPart(UploadPartRequest request) {
        return execute(new UploadPartCommand(request, multipartService));
    }

    public CompleteMultipartUploadResult completeMultipartUpload(CompleteMultipartUploadRequest request) {
        return execute(new CompleteMultipartUploadCommand(request, multipartService));
    }

    public AbortMultipartUploadResult abortMultipartUpload(AbortMultipartUploadRequest request) {
        return execute(new AbortMultipartUploadCommand(request, multipartService));
    }

    public ListMultipartUploadsResult listMultipartUploads(ListMultipartUploadsRequest request) {
        return execute(new ListMultipartUploadsCommand(request, multipartService));
    }

    public ListPartsResult listParts(ListPartsRequest request) {
        return execute(new ListPartsCommand(request, multipartService));
    }

    private <T> T execute(StorageCommand<T> command) {
        long start = System.currentTimeMillis();
        try {
            if (metricsCollector != null) {
                metricsCollector.recordRequest("storage." + command.operationName());
            }
            T result = command.execute();
            if (metricsCollector != null) {
                metricsCollector.recordLatency("storage." + command.operationName(), System.currentTimeMillis() - start);
            }
            return result;
        } catch (RuntimeException ex) {
            if (metricsCollector != null) {
                metricsCollector.recordError("storage." + command.operationName(), 500);
            }
            throw ex;
        }
    }

    private <T> T route(StorageCommand<T> command) {
        long start = System.currentTimeMillis();
        try {
            if (metricsCollector != null) {
                metricsCollector.recordRequest("storage." + command.operationName());
            }
            OperationResult<T> routed = requestRouter.route(command);
            if (!routed.success()) {
                throw new IllegalStateException(routed.message());
            }
            if (metricsCollector != null) {
                metricsCollector.recordLatency("storage." + command.operationName(), System.currentTimeMillis() - start);
            }
            return routed.value();
        } catch (RuntimeException ex) {
            if (metricsCollector != null) {
                metricsCollector.recordError("storage." + command.operationName(), 500);
            }
            throw ex;
        }
    }
}

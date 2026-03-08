package com.mycloud.storage.metadata;

import com.mycloud.storage.api.AbortMultipartUploadRequest;
import com.mycloud.storage.api.CompleteMultipartUploadRequest;
import com.mycloud.storage.api.CompleteMultipartUploadResult;
import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.api.CreateMultipartUploadResult;
import com.mycloud.storage.api.ListMultipartUploadsRequest;
import com.mycloud.storage.api.ListMultipartUploadsResult;
import com.mycloud.storage.api.ListPartsRequest;
import com.mycloud.storage.api.ListPartsResult;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.PutObjectResult;
import com.mycloud.storage.api.UploadPartRequest;
import com.mycloud.storage.api.UploadPartResult;
import com.mycloud.storage.controlplane.BucketDirectory;
import com.mycloud.storage.dataplane.StorageNodeAdapter;
import com.mycloud.storage.dataplane.StorageNodeManager;
import com.mycloud.storage.dataplane.WritePayloadResult;
import com.mycloud.storage.exception.InvalidPartException;
import com.mycloud.storage.exception.InvalidPartOrderException;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.enums.MultipartUploadState;
import com.mycloud.storage.operation.PartitionContext;
import com.mycloud.storage.repository.MultipartPartRepository;
import com.mycloud.storage.repository.MultipartUploadRepository;

import java.io.ByteArrayOutputStream;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

public final class MultipartService {

    private static final long MIN_PART_SIZE_BYTES = 5L * 1024 * 1024;

    private final BucketDirectory bucketDirectory;
    private final MetadataService metadataService;
    private final VersioningService versioningService;
    private final ObjectOperationService objectOperationService;
    private final MultipartUploadRepository multipartUploadRepository;
    private final MultipartPartRepository multipartPartRepository;
    private final StorageNodeManager storageNodeManager;

    public MultipartService(BucketDirectory bucketDirectory,
                            MetadataService metadataService,
                            VersioningService versioningService,
                            ObjectOperationService objectOperationService,
                            MultipartUploadRepository multipartUploadRepository,
                            MultipartPartRepository multipartPartRepository,
                            StorageNodeManager storageNodeManager) {
        this.bucketDirectory = Objects.requireNonNull(bucketDirectory, "bucketDirectory must not be null");
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.versioningService = Objects.requireNonNull(versioningService, "versioningService must not be null");
        this.objectOperationService = Objects.requireNonNull(objectOperationService, "objectOperationService must not be null");
        this.multipartUploadRepository = Objects.requireNonNull(multipartUploadRepository, "multipartUploadRepository must not be null");
        this.multipartPartRepository = Objects.requireNonNull(multipartPartRepository, "multipartPartRepository must not be null");
        this.storageNodeManager = Objects.requireNonNull(storageNodeManager, "storageNodeManager must not be null");
    }

    public CreateMultipartUploadResult createMultipartUpload(CreateMultipartUploadRequest request) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        String uploadId = "upload-" + UUID.randomUUID();
        String tentativeVersionId = versioningService.nextVersionId(bucket.versioningState());
        MultipartUpload upload = new MultipartUpload(
                uploadId,
                bucket.bucketId(),
                request.objectKey(),
                tentativeVersionId == null ? "null-version" : tentativeVersionId,
                request.checksumAlgorithm(),
                request.metadata(),
                System.currentTimeMillis(),
                MultipartUploadState.INITIATED
        );
        multipartUploadRepository.save(upload);
        return new CreateMultipartUploadResult(uploadId, upload.tentativeVersionId());
    }

    public UploadPartResult uploadPart(UploadPartRequest request) {
        MultipartUpload upload = findUpload(request.uploadId());
        ensureUploadInProgress(upload);

        PartitionContext context = partitionContext(upload.bucketId(), upload.objectKey());
        StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(context.leaderNodeId(), context.leaderAvailabilityZone());
        String tempManifestId = "multipart-" + upload.uploadId() + "-" + request.partNumber();
        WritePayloadResult payload = adapter.writePayload(
                tempManifestId,
                request.payload(),
                request.checksumAlgorithm() == null ? upload.checksumAlg() : request.checksumAlgorithm(),
                request.expectedChecksum()
        );

        MultipartPart part = new MultipartPart(
                upload.uploadId(),
                request.partNumber(),
                tempManifestId,
                payload.etag(),
                payload.checksumValue(),
                payload.sizeBytes()
        );
        multipartPartRepository.save(part);
        return new UploadPartResult(upload.uploadId(), request.partNumber(), payload.etag(), payload.checksumValue());
    }

    public CompleteMultipartUploadResult completeMultipartUpload(CompleteMultipartUploadRequest request) {
        MultipartUpload upload = findUpload(request.uploadId());
        ensureUploadInProgress(upload);
        if (request.parts().isEmpty()) {
            throw new InvalidPartException("No parts supplied for completion");
        }

        PartitionContext context = partitionContext(upload.bucketId(), upload.objectKey());
        StorageNodeAdapter adapter = storageNodeManager.ensureAdapter(context.leaderNodeId(), context.leaderAvailabilityZone());
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        int previousPartNumber = 0;
        int lastRequestedPart = request.parts().get(request.parts().size() - 1).partNumber();
        for (CompleteMultipartUploadRequest.PartETag partRef : request.parts()) {
            if (partRef.partNumber() <= previousPartNumber) {
                throw new InvalidPartOrderException("Parts must be supplied in ascending order");
            }
            previousPartNumber = partRef.partNumber();
        }
        previousPartNumber = 0;
        for (CompleteMultipartUploadRequest.PartETag partRef : request.parts()) {
            if (partRef.partNumber() <= previousPartNumber) {
                throw new InvalidPartOrderException("Parts must be supplied in ascending order");
            }
            MultipartPart storedPart = multipartPartRepository.findByUploadAndPart(upload.uploadId(), partRef.partNumber())
                    .orElseThrow(() -> new InvalidPartException("Missing part " + partRef.partNumber()));
            if (!storedPart.etag().equals(partRef.etag())) {
                throw new InvalidPartException("ETag mismatch for part " + partRef.partNumber());
            }
            if (partRef.partNumber() != lastRequestedPart && storedPart.sizeBytes() < MIN_PART_SIZE_BYTES) {
                throw new InvalidPartException("Part " + partRef.partNumber() + " is smaller than 5 MB");
            }
            payload.writeBytes(adapter.readPayload(storedPart.tempManifestId()));
            previousPartNumber = partRef.partNumber();
        }

        BucketDirectoryEntry bucket = bucketDirectory.getBucketById(upload.bucketId());
        PutObjectResult committed = objectOperationService.putObject(new PutObjectRequest(
                bucket.bucketName(),
                upload.objectKey(),
                payload.toByteArray(),
                upload.metadataBlob(),
                java.util.Map.of(),
                null,
                upload.checksumAlg(),
                null,
                null,
                null,
                null
        ), context, upload.tentativeVersionId());

        multipartUploadRepository.save(new MultipartUpload(
                upload.uploadId(),
                upload.bucketId(),
                upload.objectKey(),
                upload.tentativeVersionId(),
                upload.checksumAlg(),
                upload.metadataBlob(),
                upload.initiatedAt(),
                MultipartUploadState.COMPLETED
        ));
        return new CompleteMultipartUploadResult(bucket.bucketName(), upload.objectKey(), committed.versionId(), committed.etag());
    }

    public void abortMultipartUpload(AbortMultipartUploadRequest request) {
        MultipartUpload upload = findUpload(request.uploadId());
        multipartUploadRepository.save(new MultipartUpload(
                upload.uploadId(),
                upload.bucketId(),
                upload.objectKey(),
                upload.tentativeVersionId(),
                upload.checksumAlg(),
                upload.metadataBlob(),
                upload.initiatedAt(),
                MultipartUploadState.ABORTED
        ));
    }

    public ListMultipartUploadsResult listMultipartUploads(ListMultipartUploadsRequest request) {
        BucketDirectoryEntry bucket = bucketDirectory.requireActiveBucket(request.bucketName());
        List<MultipartUpload> uploads = multipartUploadRepository.findByBucket(bucket.bucketId()).stream()
                .filter(upload -> upload.state() == MultipartUploadState.INITIATED)
                .toList();
        return new ListMultipartUploadsResult(request.bucketName(), uploads);
    }

    public ListPartsResult listParts(ListPartsRequest request) {
        findUpload(request.uploadId());
        return new ListPartsResult(request.uploadId(), multipartPartRepository.findByUpload(request.uploadId()));
    }

    private MultipartUpload findUpload(String uploadId) {
        return multipartUploadRepository.findById(uploadId)
                .orElseThrow(() -> new InvalidPartException("Unknown upload: " + uploadId));
    }

    private void ensureUploadInProgress(MultipartUpload upload) {
        if (upload.state() != MultipartUploadState.INITIATED) {
            throw new InvalidPartException("Upload is not in progress: " + upload.uploadId());
        }
    }

    private PartitionContext partitionContext(String bucketId, String objectKey) {
        return PartitionContext.fromPartition(metadataService.lookupPartition(bucketId, objectKey));
    }
}

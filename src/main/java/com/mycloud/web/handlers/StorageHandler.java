package com.mycloud.web.handlers;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.api.AbortMultipartUploadRequest;
import com.mycloud.storage.api.AbortMultipartUploadResult;
import com.mycloud.storage.api.CompleteMultipartUploadRequest;
import com.mycloud.storage.api.CompleteMultipartUploadResult;
import com.mycloud.storage.api.CopyObjectRequest;
import com.mycloud.storage.api.CopyObjectResult;
import com.mycloud.storage.api.CreateBucketRequest;
import com.mycloud.storage.api.CreateMultipartUploadRequest;
import com.mycloud.storage.api.CreateMultipartUploadResult;
import com.mycloud.storage.api.DeleteBucketRequest;
import com.mycloud.storage.api.DeleteObjectRequest;
import com.mycloud.storage.api.DeleteObjectResult;
import com.mycloud.storage.api.DeleteObjectsRequest;
import com.mycloud.storage.api.DeleteObjectsResult;
import com.mycloud.storage.api.GetBucketLifecycleRequest;
import com.mycloud.storage.api.GetBucketLifecycleResult;
import com.mycloud.storage.api.GetBucketReplicationRequest;
import com.mycloud.storage.api.GetBucketReplicationResult;
import com.mycloud.storage.api.GetBucketVersioningRequest;
import com.mycloud.storage.api.GetBucketVersioningResult;
import com.mycloud.storage.api.GetObjectRequest;
import com.mycloud.storage.api.GetObjectResult;
import com.mycloud.storage.api.HeadBucketRequest;
import com.mycloud.storage.api.HeadBucketResult;
import com.mycloud.storage.api.HeadObjectRequest;
import com.mycloud.storage.api.HeadObjectResult;
import com.mycloud.storage.api.ListBucketsRequest;
import com.mycloud.storage.api.ListBucketsResult;
import com.mycloud.storage.api.ListMultipartUploadsRequest;
import com.mycloud.storage.api.ListMultipartUploadsResult;
import com.mycloud.storage.api.ListObjectVersionsRequest;
import com.mycloud.storage.api.ListObjectVersionsResult;
import com.mycloud.storage.api.ListObjectsV2Command;
import com.mycloud.storage.api.ListPartsRequest;
import com.mycloud.storage.api.ListPartsResult;
import com.mycloud.storage.api.PutBucketLifecycleRequest;
import com.mycloud.storage.api.PutBucketReplicationRequest;
import com.mycloud.storage.api.PutBucketVersioningRequest;
import com.mycloud.storage.api.PutObjectRequest;
import com.mycloud.storage.api.PutObjectResult;
import com.mycloud.storage.api.StorageAPI;
import com.mycloud.storage.api.UploadPartRequest;
import com.mycloud.storage.api.UploadPartResult;
import com.mycloud.storage.exception.StorageException;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.model.VersioningConfig;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.model.enums.VersioningState;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.ValidationException;
import com.mycloud.web.WebException;
import com.mycloud.web.json.JsonParseException;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

public final class StorageHandler extends HandlerTemplate {

    private static final String DEFAULT_TENANT = "tenant-a";
    private static final String DEFAULT_REGION = "sa-east-1";

    private final StorageServiceContext storageContext;
    private final StorageAPI storageApi;
    private final JsonParser jsonParser = new JsonParser();

    public StorageHandler(StorageServiceContext storageContext) {
        this.storageContext = storageContext;
        this.storageApi = storageContext.storageApi();
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST", "DELETE");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        String resource = params.getOrDefault("path[2]", "");
        if (!Set.of("buckets", "objects", "multipart").contains(resource)) {
            throw new ValidationException("Unknown storage resource: " + resource);
        }
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        String method = exchange.getRequestMethod().toUpperCase();
        String resource = params.getOrDefault("path[2]", "");
        String sub = params.getOrDefault("path[3]", "");

        try {
            return switch (resource) {
                case "buckets" -> handleBuckets(method, sub, params, exchange);
                case "objects" -> handleObjects(method, sub, params, exchange);
                case "multipart" -> handleMultipart(method, sub, params, exchange);
                default -> throw new ValidationException("Unknown storage resource: " + resource);
            };
        } catch (StorageException ex) {
            throw new WebException(ex.getErrorCode(), ex.getMessage(), ex.getHttpStatus());
        } catch (JsonParseException ex) {
            throw new ValidationException(ex.getMessage());
        } catch (IllegalArgumentException ex) {
            throw new ValidationException(ex.getMessage());
        }
    }

    private Object handleBuckets(String method, String sub, Map<String, String> params,
                                 HttpExchange exchange) throws Exception {
        return switch (method + ":" + sub) {
            case "GET:" -> listBuckets(params);
            case "POST:" -> createBucket(exchange);
            case "GET:head" -> headBucket(params);
            case "DELETE:" -> deleteBucket(params);
            case "GET:versioning" -> getBucketVersioning(params);
            case "POST:versioning" -> putBucketVersioning(exchange);
            case "GET:lifecycle" -> getBucketLifecycle(params);
            case "POST:lifecycle" -> putBucketLifecycle(exchange);
            case "GET:replication" -> getBucketReplication(params);
            case "POST:replication" -> putBucketReplication(exchange);
            default -> throw new ValidationException("Unknown bucket action: " + method + " " + sub);
        };
    }

    private Object handleObjects(String method, String sub, Map<String, String> params,
                                 HttpExchange exchange) throws Exception {
        return switch (method + ":" + sub) {
            case "GET:" -> listObjects(params);
            case "GET:head" -> headObject(params);
            case "GET:get" -> getObject(params);
            case "POST:" -> putObject(exchange);
            case "POST:copy" -> copyObject(exchange);
            case "POST:delete-batch" -> deleteObjects(exchange);
            case "DELETE:" -> deleteObject(params);
            case "GET:versions" -> listObjectVersions(params);
            default -> throw new ValidationException("Unknown object action: " + method + " " + sub);
        };
    }

    private Object handleMultipart(String method, String sub, Map<String, String> params,
                                   HttpExchange exchange) throws Exception {
        return switch (method + ":" + sub) {
            case "GET:" -> listMultipartUploads(params);
            case "POST:" -> createMultipartUpload(exchange);
            case "GET:parts" -> listParts(params);
            case "POST:parts" -> uploadPart(exchange);
            case "POST:complete" -> completeMultipartUpload(exchange);
            case "DELETE:" -> abortMultipartUpload(params);
            default -> throw new ValidationException("Unknown multipart action: " + method + " " + sub);
        };
    }

    private Object listBuckets(Map<String, String> params) {
        String tenantId = params.getOrDefault("tenantId", DEFAULT_TENANT);
        ListBucketsResult result = storageApi.listBuckets(new ListBucketsRequest(tenantId));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("Buckets", result.buckets().stream().map(this::bucketToMap).toList());
        return response;
    }

    private Object createBucket(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        String bucketName = requireString(body, "BucketName");
        String ownerTenantId = optionalString(body, "OwnerTenantId", DEFAULT_TENANT);
        String homeRegion = optionalString(body, "HomeRegion", DEFAULT_REGION);
        storageApi.createBucket(new CreateBucketRequest(bucketName, ownerTenantId, homeRegion));
        return headBucket(Map.of("bucketName", bucketName));
    }

    private Object headBucket(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        HeadBucketResult result = storageApi.headBucket(new HeadBucketRequest(bucketName));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("Bucket", bucketToMap(result.bucket()));
        return response;
    }

    private Object deleteBucket(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        String tenantId = params.getOrDefault("tenantId", DEFAULT_TENANT);
        storageApi.deleteBucket(new DeleteBucketRequest(bucketName, tenantId));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", bucketName);
        response.put("Deleted", true);
        return response;
    }

    private Object getBucketVersioning(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        GetBucketVersioningResult result = storageApi.getBucketVersioning(new GetBucketVersioningRequest(bucketName));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("Versioning", versioningToMap(result.config()));
        return response;
    }

    private Object putBucketVersioning(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        String bucketName = requireString(body, "BucketName");
        VersioningState state = VersioningState.valueOf(requireString(body, "State").toUpperCase());
        storageApi.putBucketVersioning(new PutBucketVersioningRequest(bucketName, state));
        return getBucketVersioning(Map.of("bucketName", bucketName));
    }

    private Object getBucketLifecycle(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        GetBucketLifecycleResult result = storageApi.getBucketLifecycleConfiguration(
                new GetBucketLifecycleRequest(bucketName)
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("Rules", result.rules().stream().map(this::lifecycleRuleToMap).toList());
        return response;
    }

    private Object putBucketLifecycle(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        String bucketName = requireString(body, "BucketName");
        String bucketId = storageApi.headBucket(new HeadBucketRequest(bucketName)).bucket().bucketId();
        List<LifecycleRule> rules = parseLifecycleRules(body.get("Rules"), bucketId);
        storageApi.putBucketLifecycleConfiguration(new PutBucketLifecycleRequest(bucketName, rules));
        return getBucketLifecycle(Map.of("bucketName", bucketName));
    }

    private Object getBucketReplication(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        GetBucketReplicationResult result = storageApi.getBucketReplication(
                new GetBucketReplicationRequest(bucketName)
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("Rules", result.rules().stream().map(this::replicationRuleToMap).toList());
        return response;
    }

    private Object putBucketReplication(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        String bucketName = requireString(body, "BucketName");
        List<ReplicationRule> rules = parseReplicationRules(body.get("Rules"));
        storageApi.putBucketReplication(new PutBucketReplicationRequest(bucketName, rules));
        return getBucketReplication(Map.of("bucketName", bucketName));
    }

    private Object listObjects(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        String prefix = params.getOrDefault("prefix", "");
        String delimiter = params.getOrDefault("delimiter", "");
        int maxKeys = optionalInt(params.get("maxKeys"), 1000);
        String continuationToken = params.get("continuationToken");

        var result = storageApi.listObjectsV2(new ListObjectsV2Command(
                bucketName,
                prefix,
                delimiter,
                maxKeys,
                continuationToken
        ));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("Prefix", result.prefix());
        response.put("Delimiter", result.delimiter());
        response.put("MaxKeys", result.maxKeys());
        response.put("Truncated", result.truncated());
        response.put("ContinuationToken", result.continuationToken());
        response.put("NextContinuationToken", result.nextContinuationToken());
        response.put("Contents", result.contents().stream().map(this::objectHeadToMap).toList());
        response.put("CommonPrefixes", result.commonPrefixes());
        response.put("KeyCount", result.keyCount());
        return response;
    }

    private Object headObject(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        String objectKey = requireQueryParam(params, "objectKey");
        String versionId = params.get("versionId");
        HeadObjectResult result = storageApi.headObject(new HeadObjectRequest(bucketName, objectKey, versionId));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("Head", objectHeadToMap(result.head()));
        response.put("Version", result.version() != null ? objectVersionToMap(result.version()) : null);
        return response;
    }

    private Object getObject(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        String objectKey = requireQueryParam(params, "objectKey");
        String versionId = params.get("versionId");
        Long rangeStart = optionalLong(params.get("rangeStart"));
        Long rangeLength = optionalLong(params.get("rangeLength"));
        GetObjectResult result = storageApi.getObject(
                new GetObjectRequest(bucketName, objectKey, versionId, rangeStart, rangeLength)
        );
        responseStatusCode = result.statusCode();
        return getObjectResultToMap(result);
    }

    private Object putObject(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        PutObjectResult result = storageApi.putObject(new PutObjectRequest(
                requireString(body, "BucketName"),
                requireString(body, "ObjectKey"),
                decodePayload(requireString(body, "PayloadBase64")),
                stringMap(body.get("Metadata")),
                stringMap(body.get("Tags")),
                nullableString(body.get("ACL")),
                parseChecksumAlgorithm(body.get("ChecksumAlgorithm")),
                nullableString(body.get("ExpectedChecksum")),
                nullableString(body.get("IfMatch")),
                nullableString(body.get("IfNoneMatch")),
                parseStorageClass(body.get("StorageClass"))
        ));
        return putObjectResultToMap(result);
    }

    private Object copyObject(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        CopyObjectResult result = storageApi.copyObject(new CopyObjectRequest(
                requireString(body, "SourceBucketName"),
                requireString(body, "SourceKey"),
                nullableString(body.get("SourceVersionId")),
                requireString(body, "DestinationBucketName"),
                requireString(body, "DestinationKey"),
                stringMap(body.get("MetadataOverride")),
                stringMap(body.get("TagsOverride")),
                parseStorageClass(body.get("StorageClass"))
        ));
        return copyObjectResultToMap(result);
    }

    private Object deleteObject(Map<String, String> params) {
        DeleteObjectResult result = storageApi.deleteObject(new DeleteObjectRequest(
                requireQueryParam(params, "bucketName"),
                requireQueryParam(params, "objectKey"),
                params.get("versionId")
        ));
        return deleteObjectResultToMap(result);
    }

    private Object deleteObjects(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        String bucketName = requireString(body, "BucketName");
        List<DeleteObjectRequest> requests = parseDeleteObjectRequests(bucketName, body.get("Objects"));
        DeleteObjectsResult result = storageApi.deleteObjects(new DeleteObjectsRequest(bucketName, requests));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("Deleted", result.deleted().stream().map(this::deleteObjectResultToMap).toList());
        response.put("Errors", result.errors());
        return response;
    }

    private Object listObjectVersions(Map<String, String> params) {
        ListObjectVersionsResult result = storageApi.listObjectVersions(new ListObjectVersionsRequest(
                requireQueryParam(params, "bucketName"),
                params.getOrDefault("prefix", ""),
                optionalInt(params.get("maxKeys"), 1000)
        ));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("Versions", result.versions().stream().map(this::objectVersionToMap).toList());
        response.put("Truncated", result.truncated());
        response.put("NextKeyMarker", result.nextKeyMarker());
        return response;
    }

    private Object listMultipartUploads(Map<String, String> params) {
        String bucketName = requireQueryParam(params, "bucketName");
        ListMultipartUploadsResult result = storageApi.listMultipartUploads(
                new ListMultipartUploadsRequest(bucketName)
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("Uploads", result.uploads().stream().map(this::multipartUploadToMap).toList());
        return response;
    }

    private Object createMultipartUpload(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        String bucketName = requireString(body, "BucketName");
        String objectKey = requireString(body, "ObjectKey");
        CreateMultipartUploadResult result = storageApi.createMultipartUpload(new CreateMultipartUploadRequest(
                bucketName,
                objectKey,
                stringMap(body.get("Metadata")),
                parseChecksumAlgorithm(body.get("ChecksumAlgorithm"))
        ));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", bucketName);
        response.put("ObjectKey", objectKey);
        response.put("UploadId", result.uploadId());
        response.put("TentativeVersionId", result.tentativeVersionId());
        return response;
    }

    private Object listParts(Map<String, String> params) {
        ListPartsResult result = storageApi.listParts(new ListPartsRequest(
                requireQueryParam(params, "bucketName"),
                requireQueryParam(params, "objectKey"),
                requireQueryParam(params, "uploadId")
        ));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("UploadId", result.uploadId());
        response.put("Parts", result.parts().stream().map(this::multipartPartToMap).toList());
        return response;
    }

    private Object uploadPart(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        UploadPartResult result = storageApi.uploadPart(new UploadPartRequest(
                requireString(body, "BucketName"),
                requireString(body, "ObjectKey"),
                requireString(body, "UploadId"),
                requiredInt(body, "PartNumber"),
                decodePayload(requireString(body, "PayloadBase64")),
                parseChecksumAlgorithm(body.get("ChecksumAlgorithm")),
                nullableString(body.get("ExpectedChecksum"))
        ));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("UploadId", result.uploadId());
        response.put("PartNumber", result.partNumber());
        response.put("ETag", result.etag());
        response.put("Checksum", result.checksum());
        return response;
    }

    private Object completeMultipartUpload(HttpExchange exchange) throws Exception {
        Map<String, Object> body = parseBody(exchange);
        CompleteMultipartUploadResult result = storageApi.completeMultipartUpload(
                new CompleteMultipartUploadRequest(
                        requireString(body, "BucketName"),
                        requireString(body, "ObjectKey"),
                        requireString(body, "UploadId"),
                        parsePartEtags(body.get("Parts"))
                )
        );
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("ObjectKey", result.objectKey());
        response.put("VersionId", result.versionId());
        response.put("ETag", result.etag());
        return response;
    }

    private Object abortMultipartUpload(Map<String, String> params) {
        AbortMultipartUploadResult result = storageApi.abortMultipartUpload(new AbortMultipartUploadRequest(
                requireQueryParam(params, "bucketName"),
                requireQueryParam(params, "objectKey"),
                requireQueryParam(params, "uploadId")
        ));
        Map<String, Object> response = new LinkedHashMap<>();
        response.put("BucketName", result.bucketName());
        response.put("ObjectKey", result.objectKey());
        response.put("UploadId", result.uploadId());
        response.put("Aborted", result.aborted());
        return response;
    }

    private Map<String, Object> bucketToMap(BucketDirectoryEntry bucket) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("BucketName", bucket.bucketName());
        map.put("BucketId", bucket.bucketId());
        map.put("OwnerTenantId", bucket.ownerTenantId());
        map.put("HomeRegion", bucket.homeRegion());
        map.put("VersioningState", bucket.versioningState().name());
        map.put("LifecycleConfigRef", bucket.lifecycleCfgRef());
        map.put("ReplicationConfigRef", bucket.replicationCfgRef());
        map.put("Status", bucket.status().name());
        map.put("CreatedAt", bucket.createdAt());
        return map;
    }

    private Map<String, Object> versioningToMap(VersioningConfig config) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("BucketId", config.bucketId());
        map.put("State", config.state().name());
        map.put("UpdatedAt", config.updatedAt());
        return map;
    }

    private Map<String, Object> lifecycleRuleToMap(LifecycleRule rule) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("RuleId", rule.ruleId());
        map.put("Enabled", rule.enabled());
        map.put("FilterPrefix", rule.filterPrefix());
        map.put("FilterTags", rule.filterTags());
        map.put("Transitions", rule.transitions().stream().map(transition -> {
            Map<String, Object> transitionMap = new LinkedHashMap<>();
            transitionMap.put("Days", transition.days());
            transitionMap.put("TargetStorageClass", transition.targetStorageClass().name());
            return transitionMap;
        }).toList());
        map.put("ExpirationDays", rule.expirationDays());
        map.put("NoncurrentVersionExpirationDays", rule.noncurrentVersionExpirationDays());
        return map;
    }

    private Map<String, Object> replicationRuleToMap(ReplicationRule rule) {
        BucketDirectoryEntry destinationBucket = storageContext.bucketDirectory().getBucketById(rule.destinationBucketId());
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("RuleId", rule.ruleId());
        map.put("DestinationBucketId", rule.destinationBucketId());
        map.put("DestinationBucketName", destinationBucket.bucketName());
        map.put("DestinationRegion", rule.destinationRegion());
        map.put("Enabled", rule.enabled());
        map.put("FilterPrefix", rule.filterPrefix());
        map.put("ReplicateDeleteMarkers", rule.replicateDeleteMarkers());
        map.put("MaxRetries", rule.maxRetries());
        return map;
    }

    private Map<String, Object> objectHeadToMap(ObjectHead head) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ObjectKey", head.objectKey());
        map.put("CurrentVersionId", head.currentVersionId());
        map.put("DeletedCurrent", head.deletedCurrent());
        map.put("ETag", head.etag());
        map.put("ChecksumAlgorithm", head.checksumAlg() != null ? head.checksumAlg().name() : null);
        map.put("ChecksumValue", head.checksumValue());
        map.put("SizeBytes", head.sizeBytes());
        map.put("StorageClass", head.storageClass().name());
        map.put("LastModifiedHlc", head.lastModifiedHlc());
        return map;
    }

    private Map<String, Object> objectVersionToMap(ObjectVersion version) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ObjectKey", version.objectKey());
        map.put("VersionId", version.versionId());
        map.put("State", version.state().name());
        map.put("ManifestId", version.manifestId());
        map.put("DeleteMarker", version.deleteMarker());
        map.put("Metadata", version.metadataBlob());
        map.put("Tags", version.tagsBlob());
        map.put("ACL", version.aclBlobOrRef());
        map.put("CreatedAt", version.createdHlc());
        map.put("SourceRegion", version.sourceRegion());
        map.put("ReplicationStatus", version.replicationStatus() != null ? version.replicationStatus().name() : null);
        map.put("ETag", version.etag());
        map.put("ChecksumAlgorithm", version.checksumAlgorithm() != null ? version.checksumAlgorithm().name() : null);
        map.put("ChecksumValue", version.checksumValue());
        map.put("SizeBytes", version.sizeBytes());
        map.put("StorageClass", version.storageClass().name());
        map.put("SourceVersionId", version.sourceVersionId());
        return map;
    }

    private Map<String, Object> multipartUploadToMap(MultipartUpload upload) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("UploadId", upload.uploadId());
        map.put("ObjectKey", upload.objectKey());
        map.put("TentativeVersionId", upload.tentativeVersionId());
        map.put("ChecksumAlgorithm", upload.checksumAlg() != null ? upload.checksumAlg().name() : null);
        map.put("Metadata", upload.metadataBlob());
        map.put("InitiatedAt", upload.initiatedAt());
        map.put("State", upload.state().name());
        return map;
    }

    private Map<String, Object> multipartPartToMap(MultipartPart part) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("PartNumber", part.partNumber());
        map.put("TempManifestId", part.tempManifestId());
        map.put("ETag", part.etag());
        map.put("Checksum", part.checksum());
        map.put("SizeBytes", part.sizeBytes());
        return map;
    }

    private Map<String, Object> getObjectResultToMap(GetObjectResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("BucketName", result.bucketName());
        map.put("ObjectKey", result.objectKey());
        map.put("VersionId", result.versionId());
        map.put("PayloadBase64", Base64.getEncoder().encodeToString(result.payload()));
        map.put("ETag", result.etag());
        map.put("ChecksumValue", result.checksumValue());
        map.put("SizeBytes", result.sizeBytes());
        map.put("StatusCode", result.statusCode());
        map.put("RangeStart", result.rangeStart());
        map.put("RangeEnd", result.rangeEnd());
        return map;
    }

    private Map<String, Object> putObjectResultToMap(PutObjectResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("BucketName", result.bucketName());
        map.put("ObjectKey", result.objectKey());
        map.put("VersionId", result.versionId());
        map.put("ETag", result.etag());
        map.put("ChecksumValue", result.checksumValue());
        return map;
    }

    private Map<String, Object> copyObjectResultToMap(CopyObjectResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("DestinationBucketName", result.destinationBucketName());
        map.put("DestinationKey", result.destinationKey());
        map.put("VersionId", result.versionId());
        map.put("ETag", result.etag());
        return map;
    }

    private Map<String, Object> deleteObjectResultToMap(DeleteObjectResult result) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("BucketName", result.bucketName());
        map.put("ObjectKey", result.objectKey());
        map.put("VersionId", result.versionId());
        map.put("DeleteMarkerCreated", result.deleteMarkerCreated());
        map.put("Deleted", result.deleted());
        return map;
    }

    private Map<String, Object> parseBody(HttpExchange exchange) throws Exception {
        String rawBody = readRequestBody(exchange);
        if (rawBody == null || rawBody.isBlank()) {
            throw new ValidationException("Request body must not be empty");
        }
        return jsonParser.parseObject(rawBody);
    }

    private String requireQueryParam(Map<String, String> params, String key) {
        String value = params.get(key);
        if (value == null || value.isBlank()) {
            throw new ValidationException("Missing required parameter: " + key);
        }
        return value;
    }

    private String requireString(Map<String, Object> body, String key) {
        String value = nullableString(body.get(key));
        if (value == null || value.isBlank()) {
            throw new ValidationException("Missing required field: " + key);
        }
        return value;
    }

    private String optionalString(Map<String, Object> body, String key, String defaultValue) {
        String value = nullableString(body.get(key));
        return value == null || value.isBlank() ? defaultValue : value;
    }

    private String nullableString(Object value) {
        if (value == null) {
            return null;
        }
        String stringValue = value.toString();
        return stringValue.isBlank() ? null : stringValue;
    }

    private int requiredInt(Map<String, Object> body, String key) {
        Object value = body.get(key);
        if (!(value instanceof Number number)) {
            throw new ValidationException("Missing required numeric field: " + key);
        }
        return number.intValue();
    }

    private int optionalInt(String value, int defaultValue) {
        if (value == null || value.isBlank()) {
            return defaultValue;
        }
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException ex) {
            throw new ValidationException("Invalid integer value: " + value);
        }
    }

    private Long optionalLong(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            throw new ValidationException("Invalid long value: " + value);
        }
    }

    @SuppressWarnings("unchecked")
    private List<LifecycleRule> parseLifecycleRules(Object rawRules, String bucketId) {
        if (!(rawRules instanceof List<?> list)) {
            return List.of();
        }
        List<LifecycleRule> rules = new ArrayList<>();
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> rawRule)) {
                throw new ValidationException("Lifecycle rules must be objects");
            }
            Map<String, Object> rule = (Map<String, Object>) rawRule;
            List<LifecycleRule.Transition> transitions = new ArrayList<>();
            Object rawTransitions = rule.get("Transitions");
            if (rawTransitions instanceof List<?> transitionList) {
                for (Object transitionEntry : transitionList) {
                    if (!(transitionEntry instanceof Map<?, ?> rawTransition)) {
                        throw new ValidationException("Lifecycle transitions must be objects");
                    }
                    Map<String, Object> transition = (Map<String, Object>) rawTransition;
                    Object daysValue = transition.get("Days");
                    if (!(daysValue instanceof Number number)) {
                        throw new ValidationException("Lifecycle transition requires numeric Days");
                    }
                    transitions.add(new LifecycleRule.Transition(
                            number.intValue(),
                            StorageClass.valueOf(requireNestedString(transition, "TargetStorageClass").toUpperCase())
                    ));
                }
            }
            rules.add(new LifecycleRule(
                    optionalRuleId(rule.get("RuleId")),
                    bucketId,
                    optionalBoolean(rule.get("Enabled"), true),
                    nullableString(rule.get("FilterPrefix")) == null ? "" : nullableString(rule.get("FilterPrefix")),
                    stringMap(rule.get("FilterTags")),
                    transitions,
                    optionalInt(rule.get("ExpirationDays"), 0),
                    optionalInt(rule.get("NoncurrentVersionExpirationDays"), 0)
            ));
        }
        return rules;
    }

    @SuppressWarnings("unchecked")
    private List<ReplicationRule> parseReplicationRules(Object rawRules) {
        if (!(rawRules instanceof List<?> list)) {
            return List.of();
        }
        List<ReplicationRule> rules = new ArrayList<>();
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> rawRule)) {
                throw new ValidationException("Replication rules must be objects");
            }
            Map<String, Object> rule = (Map<String, Object>) rawRule;
            String destinationBucketName = requireNestedString(rule, "DestinationBucketName");
            BucketDirectoryEntry destinationBucket = storageApi.headBucket(
                    new HeadBucketRequest(destinationBucketName)
            ).bucket();
            rules.add(new ReplicationRule(
                    optionalRuleId(rule.get("RuleId")),
                    "source-resolved-by-handler",
                    destinationBucket.bucketId(),
                    nullableString(rule.get("DestinationRegion")) != null
                            ? nullableString(rule.get("DestinationRegion"))
                            : destinationBucket.homeRegion(),
                    optionalBoolean(rule.get("Enabled"), true),
                    nullableString(rule.get("FilterPrefix")) == null ? "" : nullableString(rule.get("FilterPrefix")),
                    optionalBoolean(rule.get("ReplicateDeleteMarkers"), false),
                    optionalInt(rule.get("MaxRetries"), 3)
            ));
        }
        return rules;
    }

    @SuppressWarnings("unchecked")
    private List<DeleteObjectRequest> parseDeleteObjectRequests(String bucketName, Object rawObjects) {
        if (!(rawObjects instanceof List<?> list)) {
            throw new ValidationException("Objects must be an array");
        }
        List<DeleteObjectRequest> requests = new ArrayList<>();
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> rawObject)) {
                throw new ValidationException("Delete objects entries must be objects");
            }
            Map<String, Object> object = (Map<String, Object>) rawObject;
            requests.add(new DeleteObjectRequest(
                    bucketName,
                    requireNestedString(object, "ObjectKey"),
                    nullableString(object.get("VersionId"))
            ));
        }
        return requests;
    }

    @SuppressWarnings("unchecked")
    private List<CompleteMultipartUploadRequest.PartETag> parsePartEtags(Object rawParts) {
        if (!(rawParts instanceof List<?> list)) {
            throw new ValidationException("Parts must be an array");
        }
        List<CompleteMultipartUploadRequest.PartETag> parts = new ArrayList<>();
        for (Object entry : list) {
            if (!(entry instanceof Map<?, ?> rawPart)) {
                throw new ValidationException("Parts entries must be objects");
            }
            Map<String, Object> part = (Map<String, Object>) rawPart;
            Object partNumber = part.get("PartNumber");
            if (!(partNumber instanceof Number number)) {
                throw new ValidationException("PartNumber must be numeric");
            }
            parts.add(new CompleteMultipartUploadRequest.PartETag(
                    number.intValue(),
                    requireNestedString(part, "ETag")
            ));
        }
        return parts;
    }

    @SuppressWarnings("unchecked")
    private Map<String, String> stringMap(Object rawMap) {
        if (!(rawMap instanceof Map<?, ?> map)) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        ((Map<Object, Object>) map).forEach((key, value) -> result.put(String.valueOf(key), String.valueOf(value)));
        return Map.copyOf(result);
    }

    private String requireNestedString(Map<String, Object> map, String key) {
        String value = nullableString(map.get(key));
        if (value == null) {
            throw new ValidationException("Missing required field: " + key);
        }
        return value;
    }

    private String optionalRuleId(Object rawRuleId) {
        String ruleId = nullableString(rawRuleId);
        return ruleId != null ? ruleId : "rule-" + UUID.randomUUID();
    }

    private boolean optionalBoolean(Object rawValue, boolean defaultValue) {
        if (rawValue == null) {
            return defaultValue;
        }
        if (rawValue instanceof Boolean bool) {
            return bool;
        }
        return Boolean.parseBoolean(rawValue.toString());
    }

    private int optionalInt(Object rawValue, int defaultValue) {
        if (rawValue == null) {
            return defaultValue;
        }
        if (rawValue instanceof Number number) {
            return number.intValue();
        }
        try {
            return Integer.parseInt(rawValue.toString());
        } catch (NumberFormatException ex) {
            throw new ValidationException("Invalid integer value: " + rawValue);
        }
    }

    private StorageClass parseStorageClass(Object rawValue) {
        String value = nullableString(rawValue);
        if (value == null) {
            return null;
        }
        return StorageClass.valueOf(value.toUpperCase());
    }

    private ChecksumAlgorithm parseChecksumAlgorithm(Object rawValue) {
        String value = nullableString(rawValue);
        if (value == null) {
            return null;
        }
        return ChecksumAlgorithm.valueOf(value.toUpperCase());
    }

    private byte[] decodePayload(String payloadBase64) {
        try {
            return Base64.getDecoder().decode(payloadBase64);
        } catch (IllegalArgumentException ex) {
            throw new ValidationException("PayloadBase64 must be valid Base64");
        }
    }
}

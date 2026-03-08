package com.mycloud.web.handlers;

import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.web.RouteDispatcher;
import com.mycloud.web.json.JsonParser;
import com.mycloud.web.json.JsonSerializer;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageHandlerTest {

    private HttpServer server;
    private HttpClient client;
    private int port;
    private final JsonParser parser = new JsonParser();
    private final JsonSerializer serializer = new JsonSerializer();

    @BeforeEach
    void setUp() throws Exception {
        StorageServiceContext storageContext = StorageTestSupport.createContext();

        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/storage", new StorageHandler(storageContext));
        server.createContext("/api/", dispatcher);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void supportsBucketCrudAndConfigurationEndpoints() throws Exception {
        HttpResponse<String> emptyList = get("/api/storage/buckets?tenantId=tenant-a");
        assertEquals(200, emptyList.statusCode());
        assertTrue(list(body(emptyList), "Buckets").isEmpty());

        HttpResponse<String> createAlpha = post("/api/storage/buckets", Map.of(
                "BucketName", "alpha-bucket",
                "OwnerTenantId", "tenant-a",
                "HomeRegion", "sa-east-1"
        ));
        assertEquals(200, createAlpha.statusCode());
        assertEquals("alpha-bucket", map(body(createAlpha), "Bucket").get("BucketName"));

        HttpResponse<String> invalidName = post("/api/storage/buckets", Map.of("BucketName", "Bad_Name"));
        assertEquals(400, invalidName.statusCode());
        assertEquals("InvalidBucketName", errorCode(invalidName));

        HttpResponse<String> duplicate = post("/api/storage/buckets", Map.of("BucketName", "alpha-bucket"));
        assertEquals(409, duplicate.statusCode());
        assertEquals("BucketAlreadyExists", errorCode(duplicate));

        HttpResponse<String> createReplica = post("/api/storage/buckets", Map.of("BucketName", "replica-bucket"));
        assertEquals(200, createReplica.statusCode());

        HttpResponse<String> enableSourceVersioning = post("/api/storage/buckets/versioning", Map.of(
                "BucketName", "alpha-bucket",
                "State", "ENABLED"
        ));
        assertEquals(200, enableSourceVersioning.statusCode());
        assertEquals("ENABLED", map(body(enableSourceVersioning), "Versioning").get("State"));

        HttpResponse<String> lifecycle = post("/api/storage/buckets/lifecycle", Map.of(
                "BucketName", "alpha-bucket",
                "Rules", List.of(Map.of(
                        "Enabled", true,
                        "FilterPrefix", "archive/",
                        "FilterTags", Map.of("tier", "cold"),
                        "Transitions", List.of(Map.of("Days", 30, "TargetStorageClass", "GLACIER")),
                        "ExpirationDays", 90,
                        "NoncurrentVersionExpirationDays", 120
                ))
        ));
        assertEquals(200, lifecycle.statusCode());
        assertEquals(1, list(body(lifecycle), "Rules").size());

        HttpResponse<String> disabledDestinationReplication = post("/api/storage/buckets/replication", Map.of(
                "BucketName", "alpha-bucket",
                "Rules", List.of(Map.of(
                        "DestinationBucketName", "replica-bucket",
                        "Enabled", true,
                        "FilterPrefix", "archive/",
                        "ReplicateDeleteMarkers", true,
                        "MaxRetries", 5
                ))
        ));
        assertEquals(400, disabledDestinationReplication.statusCode());
        assertEquals("InvalidBucketState", errorCode(disabledDestinationReplication));

        HttpResponse<String> enableReplicaVersioning = post("/api/storage/buckets/versioning", Map.of(
                "BucketName", "replica-bucket",
                "State", "ENABLED"
        ));
        assertEquals(200, enableReplicaVersioning.statusCode());

        HttpResponse<String> replication = post("/api/storage/buckets/replication", Map.of(
                "BucketName", "alpha-bucket",
                "Rules", List.of(Map.of(
                        "DestinationBucketName", "replica-bucket",
                        "Enabled", true,
                        "FilterPrefix", "archive/",
                        "ReplicateDeleteMarkers", true,
                        "MaxRetries", 5
                ))
        ));
        assertEquals(200, replication.statusCode());
        Map<String, Object> replicationRule = map(list(body(replication), "Rules").get(0));
        assertEquals("replica-bucket", replicationRule.get("DestinationBucketName"));

        post("/api/storage/buckets", Map.of("BucketName", "occupied-bucket"));
        post("/api/storage/objects", Map.of(
                "BucketName", "occupied-bucket",
                "ObjectKey", "docs/file.txt",
                "PayloadBase64", encode("payload")
        ));
        HttpResponse<String> notEmptyDelete = delete("/api/storage/buckets?bucketName=occupied-bucket&tenantId=tenant-a");
        assertEquals(409, notEmptyDelete.statusCode());
        assertEquals("BucketNotEmpty", errorCode(notEmptyDelete));

        HttpResponse<String> deleteReplica = delete("/api/storage/buckets?bucketName=replica-bucket&tenantId=tenant-a");
        assertEquals(200, deleteReplica.statusCode());
        assertTrue((Boolean) body(deleteReplica).get("Deleted"));
    }

    @Test
    void supportsObjectEndpointsIncludingVersionsRangeReadsAndPreconditions() throws Exception {
        post("/api/storage/buckets", Map.of("BucketName", "object-bucket"));
        post("/api/storage/buckets", Map.of("BucketName", "copy-target"));
        post("/api/storage/buckets/versioning", Map.of(
                "BucketName", "object-bucket",
                "State", "ENABLED"
        ));

        HttpResponse<String> missingBucket = get("/api/storage/objects?bucketName=missing-bucket");
        assertEquals(404, missingBucket.statusCode());
        assertEquals("NoSuchBucket", errorCode(missingBucket));

        HttpResponse<String> firstPut = post("/api/storage/objects", Map.of(
                "BucketName", "object-bucket",
                "ObjectKey", "docs/readme.txt",
                "PayloadBase64", encode("payload")
        ));
        assertEquals(200, firstPut.statusCode());
        String firstVersionId = string(body(firstPut), "VersionId");

        HttpResponse<String> head = get("/api/storage/objects/head?bucketName=object-bucket&objectKey=docs/readme.txt");
        assertEquals(200, head.statusCode());
        assertEquals("docs/readme.txt", map(body(head), "Head").get("ObjectKey"));

        HttpResponse<String> listObjects = get("/api/storage/objects?bucketName=object-bucket&prefix=docs%2F&delimiter=%2F&maxKeys=10");
        assertEquals(200, listObjects.statusCode());
        assertEquals(1, list(body(listObjects), "Contents").size());

        HttpResponse<String> getObject = get("/api/storage/objects/get?bucketName=object-bucket&objectKey=docs/readme.txt");
        assertEquals(200, getObject.statusCode());
        assertEquals("payload", decode(string(body(getObject), "PayloadBase64")));

        HttpResponse<String> rangeObject = get("/api/storage/objects/get?bucketName=object-bucket&objectKey=docs/readme.txt&rangeStart=1&rangeLength=3");
        assertEquals(206, rangeObject.statusCode());
        assertEquals("ayl", decode(string(body(rangeObject), "PayloadBase64")));

        HttpResponse<String> precondition = post("/api/storage/objects", Map.of(
                "BucketName", "object-bucket",
                "ObjectKey", "docs/readme.txt",
                "PayloadBase64", encode("next"),
                "IfMatch", "bad-etag"
        ));
        assertEquals(412, precondition.statusCode());
        assertEquals("PreconditionFailed", errorCode(precondition));

        HttpResponse<String> secondPut = post("/api/storage/objects", Map.of(
                "BucketName", "object-bucket",
                "ObjectKey", "docs/readme.txt",
                "PayloadBase64", encode("v2")
        ));
        assertEquals(200, secondPut.statusCode());

        HttpResponse<String> copy = post("/api/storage/objects/copy", Map.of(
                "SourceBucketName", "object-bucket",
                "SourceKey", "docs/readme.txt",
                "DestinationBucketName", "copy-target",
                "DestinationKey", "archive/readme-copy.txt"
        ));
        assertEquals(200, copy.statusCode());
        assertEquals("copy-target", body(copy).get("DestinationBucketName"));

        post("/api/storage/objects", Map.of(
                "BucketName", "copy-target",
                "ObjectKey", "archive/delete-me.txt",
                "PayloadBase64", encode("gone")
        ));
        HttpResponse<String> deleteBatch = post("/api/storage/objects/delete-batch", Map.of(
                "BucketName", "copy-target",
                "Objects", List.of(
                        Map.of("ObjectKey", "archive/readme-copy.txt"),
                        Map.of("ObjectKey", "archive/delete-me.txt")
                )
        ));
        assertEquals(200, deleteBatch.statusCode());
        assertEquals(2, list(body(deleteBatch), "Deleted").size());
        assertTrue(values(body(deleteBatch), "Errors").isEmpty());

        HttpResponse<String> deleteMarker = delete("/api/storage/objects?bucketName=object-bucket&objectKey=docs/readme.txt");
        assertEquals(200, deleteMarker.statusCode());
        assertTrue((Boolean) body(deleteMarker).get("DeleteMarkerCreated"));

        HttpResponse<String> currentAfterDelete = get("/api/storage/objects/get?bucketName=object-bucket&objectKey=docs/readme.txt");
        assertEquals(404, currentAfterDelete.statusCode());
        assertEquals("NoSuchKey", errorCode(currentAfterDelete));

        HttpResponse<String> versions = get("/api/storage/objects/versions?bucketName=object-bucket&prefix=docs%2F&maxKeys=10");
        assertEquals(200, versions.statusCode());
        List<Map<String, Object>> versionItems = list(versions.body(), "Versions");
        assertEquals(3, versionItems.size());
        assertTrue(versionItems.stream().anyMatch(item -> Boolean.TRUE.equals(item.get("DeleteMarker"))));

        HttpResponse<String> firstVersionGet = get("/api/storage/objects/get?bucketName=object-bucket&objectKey=docs/readme.txt&versionId=" + firstVersionId);
        assertEquals(200, firstVersionGet.statusCode());
        assertEquals("payload", decode(string(body(firstVersionGet), "PayloadBase64")));

        String deleteMarkerVersionId = versionItems.stream()
                .filter(item -> Boolean.TRUE.equals(item.get("DeleteMarker")))
                .map(item -> item.get("VersionId").toString())
                .findFirst()
                .orElseThrow();
        HttpResponse<String> deleteSpecificVersion = delete(
                "/api/storage/objects?bucketName=object-bucket&objectKey=docs/readme.txt&versionId=" + deleteMarkerVersionId
        );
        assertEquals(200, deleteSpecificVersion.statusCode());
        assertEquals(deleteMarkerVersionId, body(deleteSpecificVersion).get("VersionId"));
    }

    @Test
    void supportsMultipartEndpointsAndKeepsObjectsInvisibleUntilComplete() throws Exception {
        post("/api/storage/buckets", Map.of("BucketName", "multipart-bucket"));

        HttpResponse<String> createUpload = post("/api/storage/multipart", Map.of(
                "BucketName", "multipart-bucket",
                "ObjectKey", "videos/final.bin"
        ));
        assertEquals(200, createUpload.statusCode());
        String uploadId = string(body(createUpload), "UploadId");

        HttpResponse<String> uploads = get("/api/storage/multipart?bucketName=multipart-bucket");
        assertEquals(200, uploads.statusCode());
        assertEquals(1, list(body(uploads), "Uploads").size());

        HttpResponse<String> objectsBeforeComplete = get("/api/storage/objects?bucketName=multipart-bucket");
        assertEquals(200, objectsBeforeComplete.statusCode());
        assertTrue(list(body(objectsBeforeComplete), "Contents").isEmpty());

        HttpResponse<String> uploadPart = post("/api/storage/multipart/parts", Map.of(
                "BucketName", "multipart-bucket",
                "ObjectKey", "videos/final.bin",
                "UploadId", uploadId,
                "PartNumber", 1,
                "PayloadBase64", encode("tail")
        ));
        assertEquals(200, uploadPart.statusCode());
        String etag = string(body(uploadPart), "ETag");

        HttpResponse<String> parts = get("/api/storage/multipart/parts?bucketName=multipart-bucket&objectKey=videos/final.bin&uploadId=" + uploadId);
        assertEquals(200, parts.statusCode());
        assertEquals(1, list(body(parts), "Parts").size());

        HttpResponse<String> complete = post("/api/storage/multipart/complete", Map.of(
                "BucketName", "multipart-bucket",
                "ObjectKey", "videos/final.bin",
                "UploadId", uploadId,
                "Parts", List.of(Map.of("PartNumber", 1, "ETag", etag))
        ));
        assertEquals(200, complete.statusCode());
        assertNotNull(body(complete).get("VersionId"));

        HttpResponse<String> objectAfterComplete = get("/api/storage/objects/get?bucketName=multipart-bucket&objectKey=videos/final.bin");
        assertEquals(200, objectAfterComplete.statusCode());
        assertEquals("tail", decode(string(body(objectAfterComplete), "PayloadBase64")));

        HttpResponse<String> secondUpload = post("/api/storage/multipart", Map.of(
                "BucketName", "multipart-bucket",
                "ObjectKey", "videos/aborted.bin"
        ));
        String abortedUploadId = string(body(secondUpload), "UploadId");
        HttpResponse<String> abort = delete(
                "/api/storage/multipart?bucketName=multipart-bucket&objectKey=videos/aborted.bin&uploadId=" + abortedUploadId
        );
        assertEquals(200, abort.statusCode());
        assertTrue((Boolean) body(abort).get("Aborted"));
    }

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, Map<String, Object> body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(serializer.serialize(body)))
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> delete(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .DELETE()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private Map<String, Object> body(HttpResponse<String> response) {
        return parser.parseObject(response.body());
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Map<String, Object> body, String key) {
        return (Map<String, Object>) body.get(key);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> map(Object value) {
        return (Map<String, Object>) value;
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(String rawJson, String key) {
        return (List<Map<String, Object>>) parser.parseObject(rawJson).get(key);
    }

    @SuppressWarnings("unchecked")
    private List<Map<String, Object>> list(Map<String, Object> body, String key) {
        return (List<Map<String, Object>>) body.get(key);
    }

    @SuppressWarnings("unchecked")
    private List<Object> values(Map<String, Object> body, String key) {
        return (List<Object>) body.get(key);
    }

    @SuppressWarnings("unchecked")
    private Map<String, Object> error(HttpResponse<String> response) {
        return (Map<String, Object>) body(response).get("Error");
    }

    private String errorCode(HttpResponse<String> response) {
        return error(response).get("Code").toString();
    }

    private String string(Map<String, Object> body, String key) {
        return body.get(key).toString();
    }

    private String encode(String payload) {
        return Base64.getEncoder().encodeToString(payload.getBytes(StandardCharsets.UTF_8));
    }

    private String decode(String payloadBase64) {
        return new String(Base64.getDecoder().decode(payloadBase64), StandardCharsets.UTF_8);
    }
}

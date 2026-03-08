package com.mycloud.storage.api;

import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageTestSupport;
import com.mycloud.storage.exception.NoSuchKeyException;
import com.mycloud.storage.model.enums.StorageClass;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StorageAPITest {

    @Test
    void dispatchesBucketObjectAndBatchOperations() {
        StorageServiceContext context = StorageTestSupport.createContext();
        context.storageApi().createBucket(new CreateBucketRequest("api-bucket", "tenant-a", "sa-east-1"));
        context.storageApi().putObject(new PutObjectRequest(
                "api-bucket", "docs/file.txt", "payload".getBytes(StandardCharsets.UTF_8), null, null,
                null, null, null, null, null, StorageClass.STANDARD
        ));

        GetObjectResult range = context.storageApi().getObject(new GetObjectRequest("api-bucket", "docs/file.txt", null, 1L, 3L));
        context.storageApi().copyObject(new CopyObjectRequest(
                "api-bucket", "docs/file.txt", null, "api-bucket", "docs/file-copy.txt", Map.of("copied", "true"), Map.of(), StorageClass.STANDARD
        ));
        DeleteObjectsResult deleteResult = context.storageApi().deleteObjects(new DeleteObjectsRequest(
                "api-bucket",
                List.of(
                        new DeleteObjectRequest("api-bucket", "docs/file.txt", null),
                        new DeleteObjectRequest("api-bucket", "docs/file-copy.txt", null)
                )
        ));

        assertArrayEquals("ayl".getBytes(StandardCharsets.UTF_8), range.payload());
        assertEquals(206, range.statusCode());
        assertEquals(2, deleteResult.deleted().size());
        assertThrows(NoSuchKeyException.class, () -> context.storageApi().getObject(
                new GetObjectRequest("api-bucket", "missing.txt", null, null, null)
        ));
    }

    @Test
    void integratesWithGatewayFilterChain() throws Exception {
        StorageServiceContext context = StorageTestSupport.createContext();
        GatewayRequest request = new GatewayRequest("GET", "/storage/buckets", Map.of(), new byte[0]);
        GatewayResponse response = new GatewayResponse();
        FilterChain chain = new FilterChain(List.of(
                context.admissionFilter(),
                new GatewayFilter() {
                    @Override
                    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain) {
                        response.setStatusCode(200);
                        response.setBody("ok");
                    }

                    @Override
                    public int getOrder() {
                        return 40;
                    }
                }
        ));

        chain.doFilter(request, response);

        assertEquals(200, response.getStatusCode());
        assertEquals("ok", new String(response.getBody(), StandardCharsets.UTF_8));
    }
}

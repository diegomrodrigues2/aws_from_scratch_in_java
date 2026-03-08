package com.mycloud.web;

import com.mycloud.service.DataPlaneTestHelper;
import com.mycloud.web.json.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DataPlaneHttpServerStorageTest {

    private DataPlaneHttpServer server;

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop();
        }
        DataPlaneTestHelper.resetInstance();
    }

    @Test
    void registersStorageHandlerAtApiStorage() throws Exception {
        DataPlaneTestHelper.resetInstance();
        server = new DataPlaneHttpServer(0);
        server.start();

        HttpClient client = HttpClient.newHttpClient();
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + server.getPort() + "/api/storage/buckets?tenantId=tenant-a"))
                .GET()
                .build();
        HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        Map<String, Object> body = new JsonParser().parseObject(response.body());
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> buckets = (List<Map<String, Object>>) body.get("Buckets");
        assertTrue(buckets.isEmpty());
    }
}

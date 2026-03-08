package com.mycloud.web.handlers;

import com.mycloud.compute.ComputeServiceConfig;
import com.mycloud.compute.ComputeServiceContext;
import com.mycloud.compute.ComputeServiceFactory;
import com.mycloud.compute.api.ComputeAPI;
import com.mycloud.service.DataPlane;
import com.mycloud.service.DataPlaneFactory;
import com.mycloud.service.DataPlaneTestHelper;
import com.mycloud.web.RouteDispatcher;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Integration tests for ComputeHandler using a real HttpServer on port 0.
 *
 * Requisitos: 1.1–1.6, 2.1–2.5, 3.1–3.3, 4.1–4.3, 5.1–5.3, 6.1–6.3, 7.1–7.4
 */
class ComputeHandlerTest {

    private HttpServer server;
    private HttpClient client;
    private int port;

    @BeforeEach
    void setUp() throws Exception {
        DataPlaneTestHelper.resetInstance();
        DataPlane dataPlane = DataPlaneFactory.createAndInitialize();

        ComputeServiceConfig config = new ComputeServiceConfig(
                dataPlane.getLockManager(),
                dataPlane.getServiceRegistry(),
                dataPlane.getLoadBalancer(),
                null,
                null,
                null,
                null,
                false  // skip demo data seeding in tests
        );
        ComputeServiceContext computeCtx = ComputeServiceFactory.create(config);
        ComputeAPI computeAPI = computeCtx.computeAPI();

        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/compute", new ComputeHandler(computeAPI));
        server.createContext("/api/", dispatcher);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
        DataPlaneTestHelper.resetInstance();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET()
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .header("Content-Type", "application/json")
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString());
    }

    // -------------------------------------------------------------------------
    // GET /api/compute/instances
    // -------------------------------------------------------------------------

    @Test
    void testDescribeInstancesReturnsEmptyList() throws Exception {
        HttpResponse<String> response = get("/api/compute/instances");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        List<?> instances = (List<?>) body.get("Instances");
        assertNotNull(instances, "Instances must be present");
        assertTrue(instances.isEmpty(), "Instances must be empty with no registered instances");
    }

    @Test
    void testDescribeInstancesWithStateFilterReturnsEmpty() throws Exception {
        HttpResponse<String> response = get("/api/compute/instances?state=RUNNING");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        List<?> instances = (List<?>) body.get("Instances");
        assertNotNull(instances);
        assertTrue(instances.isEmpty());
    }

    // -------------------------------------------------------------------------
    // GET /api/compute/instances/status
    // -------------------------------------------------------------------------

    @Test
    void testDescribeInstanceStatusReturnsEmptyList() throws Exception {
        HttpResponse<String> response = get("/api/compute/instances/status");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        List<?> statuses = (List<?>) body.get("Statuses");
        assertNotNull(statuses, "Statuses must be present");
        assertTrue(statuses.isEmpty(), "Statuses must be empty with no registered instances");
    }

    // -------------------------------------------------------------------------
    // POST /api/compute/instances/run
    // -------------------------------------------------------------------------

    @Test
    void testRunInstancesEmptyBody() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/run", "");
        assertEquals(400, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error must be present");
    }

    @Test
    void testRunInstancesMissingSubnetId() throws Exception {
        String requestBody = "{\"InstanceTypeId\":\"m5.large\",\"ImageId\":\"ami-123\","
                + "\"MinCount\":1,\"MaxCount\":1}";
        HttpResponse<String> response = post("/api/compute/instances/run", requestBody);
        assertEquals(400, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error);
    }

    @Test
    void testRunInstancesMinCountZero() throws Exception {
        String requestBody = "{\"InstanceTypeId\":\"m5.large\",\"ImageId\":\"ami-123\","
                + "\"SubnetId\":\"subnet-abc\",\"MinCount\":0,\"MaxCount\":1}";
        HttpResponse<String> response = post("/api/compute/instances/run", requestBody);
        assertEquals(400, response.statusCode());
    }

    @Test
    void testRunInstancesMaxCountLessThanMinCount() throws Exception {
        String requestBody = "{\"InstanceTypeId\":\"m5.large\",\"ImageId\":\"ami-123\","
                + "\"SubnetId\":\"subnet-abc\",\"MinCount\":5,\"MaxCount\":2}";
        HttpResponse<String> response = post("/api/compute/instances/run", requestBody);
        assertEquals(400, response.statusCode());
    }

    @Test
    void testRunInstancesValidBodyReturnsErrorWhenResourcesMissing() throws Exception {
        // In-memory repos have no images/subnets/instance types, so admission fails
        String requestBody = "{\"InstanceTypeId\":\"m5.large\",\"ImageId\":\"ami-123\","
                + "\"SubnetId\":\"subnet-abc\",\"MinCount\":1,\"MaxCount\":1}";
        HttpResponse<String> response = post("/api/compute/instances/run", requestBody);
        // With empty in-memory repos, admission fails — expect a non-200 error response
        assertNotEquals(200, response.statusCode(),
                "RunInstances with missing resources must not return 200");
    }

    // -------------------------------------------------------------------------
    // POST /api/compute/instances/stop
    // -------------------------------------------------------------------------

    @Test
    void testStopInstancesEmptyList() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/stop",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode());
    }

    @Test
    void testStopInstancesNonExistentId() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/stop",
                "{\"InstanceIds\":[\"i-nonexistent\"]}");
        assertEquals(400, response.statusCode());
    }

    // -------------------------------------------------------------------------
    // POST /api/compute/instances/start
    // -------------------------------------------------------------------------

    @Test
    void testStartInstancesEmptyList() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/start",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode());
    }

    @Test
    void testStartInstancesNonExistentId() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/start",
                "{\"InstanceIds\":[\"i-nonexistent\"]}");
        assertEquals(400, response.statusCode());
    }

    // -------------------------------------------------------------------------
    // POST /api/compute/instances/reboot
    // -------------------------------------------------------------------------

    @Test
    void testRebootInstancesEmptyList() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/reboot",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode());
    }

    @Test
    void testRebootInstancesNonExistentId() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/reboot",
                "{\"InstanceIds\":[\"i-nonexistent\"]}");
        assertEquals(400, response.statusCode());
    }

    // -------------------------------------------------------------------------
    // POST /api/compute/instances/terminate
    // -------------------------------------------------------------------------

    @Test
    void testTerminateInstancesEmptyList() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/terminate",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode());
    }

    @Test
    void testTerminateInstancesNonExistentId() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/terminate",
                "{\"InstanceIds\":[\"i-nonexistent\"]}");
        assertEquals(400, response.statusCode());
    }

    // -------------------------------------------------------------------------
    // Invalid route
    // -------------------------------------------------------------------------

    @Test
    void testInvalidRoute() throws Exception {
        HttpResponse<String> response = get("/api/compute/invalid");
        assertEquals(400, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error must be present for invalid route");
    }
}

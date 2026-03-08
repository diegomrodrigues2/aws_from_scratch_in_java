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
import com.mycloud.web.json.JsonSerializer;
import com.sun.net.httpserver.HttpServer;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;
import net.jqwik.api.constraints.StringLength;
import net.jqwik.api.lifecycle.AfterProperty;
import net.jqwik.api.lifecycle.BeforeProperty;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based tests for ComputeHandler using jqwik + real HttpServer.
 *
 * Testa propriedades universais sobre o comportamento do handler via HTTP:
 * - Validação de campos obrigatórios ausentes → 400
 * - Estrutura da resposta de DescribeInstances
 * - Operações de ciclo de vida com IDs inexistentes → 400
 * - Filtros de estado retornam 200 (mesmo com lista vazia)
 *
 * Requisitos: 8.1–8.5, 2.3, 2.4, 3.2, 4.2, 5.2, 6.2, 13.1–13.4, 1.2–1.4, 3.1, 4.1, 5.1, 6.1
 */
class ComputeHandlerPropertyTest {

    private HttpServer server;
    private HttpClient client;
    private int port;

    @BeforeProperty
    void setUp() throws Exception {
        DataPlaneTestHelper.resetInstance();
        DataPlane dataPlane = DataPlaneFactory.createAndInitialize();

        ComputeServiceConfig config = new ComputeServiceConfig(
                dataPlane.getLockManager(),
                dataPlane.getServiceRegistry(),
                dataPlane.getLoadBalancer(),
                null,
                null,
                null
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

    @AfterProperty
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

    // =========================================================================
    // Property 5: Resposta de DescribeInstances tem estrutura correta
    // Valida: Requisitos 8.1, 8.2, 8.3, 8.5
    // =========================================================================

    /**
     * Property 5: GET /api/compute/instances always returns 200 with an Instances list.
     * Even with an empty in-memory backend, the response structure must be valid.
     */
    @Property(tries = 20)
    void property5_describeInstancesResponseHasCorrectStructure() throws Exception {
        HttpResponse<String> response = get("/api/compute/instances");
        assertEquals(200, response.statusCode(),
                "DescribeInstances must always return 200");

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        assertNotNull(body.get("Instances"), "Response must contain Instances key");
        assertTrue(body.get("Instances") instanceof List,
                "Instances must be a list");
    }

    /**
     * Property 5b: GET /api/compute/instances/status always returns 200 with a Statuses list.
     */
    @Property(tries = 20)
    void property5_describeInstanceStatusResponseHasCorrectStructure() throws Exception {
        HttpResponse<String> response = get("/api/compute/instances/status");
        assertEquals(200, response.statusCode(),
                "DescribeInstanceStatus must always return 200");

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        assertNotNull(body.get("Statuses"), "Response must contain Statuses key");
        assertTrue(body.get("Statuses") instanceof List,
                "Statuses must be a list");
    }

    // =========================================================================
    // Property 6: LaunchRequest — campos ausentes sempre retornam 400
    // Valida: Requisito 8.4
    // =========================================================================

    /**
     * Property 6: Any LaunchRequest missing SubnetId returns 400.
     */
    @Property(tries = 30)
    void property6_missingSubnetIdAlwaysReturns400(
            @ForAll("instanceTypeIds") String instanceTypeId,
            @ForAll("imageIds") String imageId) throws Exception {

        Map<String, Object> requestMap = new LinkedHashMap<>();
        requestMap.put("InstanceTypeId", instanceTypeId);
        requestMap.put("ImageId", imageId);
        // SubnetId intentionally omitted
        requestMap.put("MinCount", 1);
        requestMap.put("MaxCount", 1);

        String json = new JsonSerializer().serialize(requestMap);
        HttpResponse<String> response = post("/api/compute/instances/run", json);
        assertEquals(400, response.statusCode(),
                "Missing SubnetId must return 400");
    }

    /**
     * Property 6b: Any LaunchRequest missing ImageId returns 400.
     */
    @Property(tries = 30)
    void property6_missingImageIdAlwaysReturns400(
            @ForAll("instanceTypeIds") String instanceTypeId,
            @ForAll @StringLength(min = 3, max = 20) String subnetId) throws Exception {

        Map<String, Object> requestMap = new LinkedHashMap<>();
        requestMap.put("InstanceTypeId", instanceTypeId);
        // ImageId intentionally omitted
        requestMap.put("SubnetId", subnetId);
        requestMap.put("MinCount", 1);
        requestMap.put("MaxCount", 1);

        String json = new JsonSerializer().serialize(requestMap);
        HttpResponse<String> response = post("/api/compute/instances/run", json);
        assertEquals(400, response.statusCode(),
                "Missing ImageId must return 400");
    }

    // =========================================================================
    // Property 3: Validação de campos obrigatórios — MinCount/MaxCount inválidos → 400
    // Valida: Requisitos 2.3, 2.4
    // =========================================================================

    /**
     * Property 3: MinCount < 1 always returns 400.
     */
    @Property(tries = 30)
    void property3_minCountLessThanOneAlwaysReturns400(
            @ForAll("negativeOrZeroCounts") int minCount) throws Exception {

        Map<String, Object> requestMap = new LinkedHashMap<>();
        requestMap.put("InstanceTypeId", "m5.large");
        requestMap.put("ImageId", "ami-test");
        requestMap.put("SubnetId", "subnet-test");
        requestMap.put("MinCount", minCount);
        requestMap.put("MaxCount", 1);

        String json = new JsonSerializer().serialize(requestMap);
        HttpResponse<String> response = post("/api/compute/instances/run", json);
        assertEquals(400, response.statusCode(),
                "MinCount=" + minCount + " must return 400");
    }

    /**
     * Property 3b: MaxCount < MinCount always returns 400.
     */
    @Property(tries = 30)
    void property3_maxCountLessThanMinCountAlwaysReturns400(
            @ForAll("positiveCounts") int minCount) throws Exception {

        int maxCount = minCount - 1; // always less than minCount
        Map<String, Object> requestMap = new LinkedHashMap<>();
        requestMap.put("InstanceTypeId", "m5.large");
        requestMap.put("ImageId", "ami-test");
        requestMap.put("SubnetId", "subnet-test");
        requestMap.put("MinCount", minCount);
        requestMap.put("MaxCount", maxCount);

        String json = new JsonSerializer().serialize(requestMap);
        HttpResponse<String> response = post("/api/compute/instances/run", json);
        assertEquals(400, response.statusCode(),
                "MaxCount=" + maxCount + " < MinCount=" + minCount + " must return 400");
    }

    // =========================================================================
    // Property 4: Exceções da ComputeAPI → 400 (IllegalArgumentException → ValidationException)
    // Valida: Requisitos 13.1–13.4
    // =========================================================================

    /**
     * Property 4: stop/start/reboot/terminate with non-existent instance IDs returns 400.
     * IllegalArgumentException from ComputeAPI maps to ValidationException (400).
     */
    @Property(tries = 20)
    void property4_stopNonExistentInstanceReturns400(
            @ForAll("fakeInstanceIds") String instanceId) throws Exception {

        String json = "{\"InstanceIds\":[\"" + instanceId + "\"]}";
        HttpResponse<String> response = post("/api/compute/instances/stop", json);
        assertEquals(400, response.statusCode(),
                "Stop of non-existent instance must return 400");
    }

    @Property(tries = 20)
    void property4_startNonExistentInstanceReturns400(
            @ForAll("fakeInstanceIds") String instanceId) throws Exception {

        String json = "{\"InstanceIds\":[\"" + instanceId + "\"]}";
        HttpResponse<String> response = post("/api/compute/instances/start", json);
        assertEquals(400, response.statusCode(),
                "Start of non-existent instance must return 400");
    }

    @Property(tries = 20)
    void property4_rebootNonExistentInstanceReturns400(
            @ForAll("fakeInstanceIds") String instanceId) throws Exception {

        String json = "{\"InstanceIds\":[\"" + instanceId + "\"]}";
        HttpResponse<String> response = post("/api/compute/instances/reboot", json);
        assertEquals(400, response.statusCode(),
                "Reboot of non-existent instance must return 400");
    }

    @Property(tries = 20)
    void property4_terminateNonExistentInstanceReturns400(
            @ForAll("fakeInstanceIds") String instanceId) throws Exception {

        String json = "{\"InstanceIds\":[\"" + instanceId + "\"]}";
        HttpResponse<String> response = post("/api/compute/instances/terminate", json);
        assertEquals(400, response.statusCode(),
                "Terminate of non-existent instance must return 400");
    }

    // =========================================================================
    // Property 1: Filtros de DescribeInstances retornam 200 (mesmo com lista vazia)
    // Valida: Requisitos 1.2, 1.3, 1.4
    // =========================================================================

    /**
     * Property 1: GET /api/compute/instances?state=X always returns 200 for any valid state.
     * With an empty backend the list is empty, but the response is always well-formed.
     */
    @Property(tries = 20)
    void property1_describeInstancesWithStateFilterAlwaysReturns200(
            @ForAll("instanceStates") String state) throws Exception {

        HttpResponse<String> response = get("/api/compute/instances?state=" + state);
        assertEquals(200, response.statusCode(),
                "DescribeInstances with state=" + state + " must return 200");

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());
        assertNotNull(body.get("Instances"), "Instances key must be present");
    }

    // =========================================================================
    // Property 2: Empty InstanceIds always returns 400 for lifecycle operations
    // Valida: Requisitos 3.1, 4.1, 5.1, 6.1
    // =========================================================================

    /**
     * Property 2: Empty InstanceIds list always returns 400 for all lifecycle operations.
     */
    @Property(tries = 20)
    void property2_emptyInstanceIdsAlwaysReturns400ForStop() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/stop",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode(),
                "Empty InstanceIds for stop must return 400");
    }

    @Property(tries = 20)
    void property2_emptyInstanceIdsAlwaysReturns400ForStart() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/start",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode(),
                "Empty InstanceIds for start must return 400");
    }

    @Property(tries = 20)
    void property2_emptyInstanceIdsAlwaysReturns400ForReboot() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/reboot",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode(),
                "Empty InstanceIds for reboot must return 400");
    }

    @Property(tries = 20)
    void property2_emptyInstanceIdsAlwaysReturns400ForTerminate() throws Exception {
        HttpResponse<String> response = post("/api/compute/instances/terminate",
                "{\"InstanceIds\":[]}");
        assertEquals(400, response.statusCode(),
                "Empty InstanceIds for terminate must return 400");
    }

    // =========================================================================
    // Arbitraries
    // =========================================================================

    @Provide
    Arbitrary<String> instanceTypeIds() {
        return Arbitraries.of("m5.large", "m5.xlarge", "c5.large", "t3.micro", "r5.large");
    }

    @Provide
    Arbitrary<String> imageIds() {
        return Arbitraries.strings().alpha().ofMinLength(3).ofMaxLength(12)
                .map(s -> "ami-" + s);
    }

    @Provide
    Arbitrary<Integer> negativeOrZeroCounts() {
        return Arbitraries.integers().between(-100, 0);
    }

    @Provide
    Arbitrary<Integer> positiveCounts() {
        return Arbitraries.integers().between(2, 50);
    }

    @Provide
    Arbitrary<String> fakeInstanceIds() {
        return Arbitraries.strings().alpha().ofMinLength(3).ofMaxLength(10)
                .map(s -> "i-fake-" + s);
    }

    @Provide
    Arbitrary<String> instanceStates() {
        return Arbitraries.of("RUNNING", "STOPPED", "PENDING", "TERMINATED", "STOPPING");
    }
}

package com.mycloud.web.handlers;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.observability.SLOConfig;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.service.DataPlane;
import com.mycloud.service.DataPlaneFactory;
import com.mycloud.service.DataPlaneTestHelper;
import com.mycloud.web.RouteDispatcher;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpServer;
import net.jqwik.api.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property tests for ServiceDiscoveryHandler (Properties 13 and 14)
 * and MetricsHandler (Property 15).
 *
 * <p>Uses a real HttpServer on port 0 + HttpClient pattern.
 */
class ServiceDiscoveryHandlerPropertyTest {

    private HttpServer server;
    private HttpClient client;
    private int port;
    private DataPlane dataPlane;
    private InMemoryMetricsRepository metricsRepository;

    @BeforeEach
    void setUp() throws IOException {
        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();
        metricsRepository = new InMemoryMetricsRepository();

        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/services", new ServiceDiscoveryHandler(dataPlane));
        dispatcher.register("/api/metrics",  new MetricsHandler(dataPlane, metricsRepository));
        dispatcher.register("/api/slos",     new SLOHandler(dataPlane, List.of(
                new SLOHandler.SLOEntry("payment-service",
                        new SLOConfig("latency.p95", 10.0, 60_000L)))));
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

    private ServiceInstance makeInstance(String serviceId, String instanceId) {
        return new ServiceInstance(serviceId, instanceId, "10.0.0.1", 8080,
                "1.0.0", "/health", Map.of(), HealthStatus.HEALTHY);
    }

    // =========================================================================
    // Property 13: Service Discovery retorna instâncias agrupadas por serviceId
    // Validates: Requirements 4.1, 4.5
    // =========================================================================

    /**
     * Property 13: Service Discovery retorna instâncias agrupadas por serviceId
     *
     * <p>For any set of registered instances, GET /api/services returns all instances
     * grouped by serviceId, each with HealthStatus.
     *
     * <p><b>Validates: Requirements 4.1, 4.5</b>
     */
    @Test
    void property13_listAllServicesGroupedByServiceId() throws Exception {
        dataPlane.getServiceRegistry().register(makeInstance("svc-a", "inst-1"));
        dataPlane.getServiceRegistry().register(makeInstance("svc-a", "inst-2"));
        dataPlane.getServiceRegistry().register(makeInstance("svc-b", "inst-3"));

        HttpResponse<String> response = get("/api/services");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> services = (Map<String, Object>) body.get("Services");
        assertNotNull(services, "Services map must be present");

        assertTrue(services.containsKey("svc-a"), "svc-a must be present");
        assertTrue(services.containsKey("svc-b"), "svc-b must be present");

        @SuppressWarnings("unchecked")
        List<Object> svcAInstances = (List<Object>) services.get("svc-a");
        assertEquals(2, svcAInstances.size(), "svc-a must have 2 instances");

        @SuppressWarnings("unchecked")
        List<Object> svcBInstances = (List<Object>) services.get("svc-b");
        assertEquals(1, svcBInstances.size(), "svc-b must have 1 instance");
    }

    @Test
    void property13_eachInstanceContainsHealthStatus() throws Exception {
        dataPlane.getServiceRegistry().register(makeInstance("svc-health", "inst-h1"));

        HttpResponse<String> response = get("/api/services");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> services = (Map<String, Object>) body.get("Services");
        @SuppressWarnings("unchecked")
        List<Object> instances = (List<Object>) services.get("svc-health");
        assertNotNull(instances, "Instances list must be present");
        assertFalse(instances.isEmpty(), "Instances list must not be empty");

        @SuppressWarnings("unchecked")
        Map<String, Object> inst = (Map<String, Object>) instances.get(0);
        assertNotNull(inst.get("HealthStatus"), "HealthStatus must be present in each instance");
        assertEquals("HEALTHY", inst.get("HealthStatus"), "HealthStatus must be HEALTHY");
    }

    @Test
    void property13_emptyRegistryReturnsEmptyServicesMap() throws Exception {
        HttpResponse<String> response = get("/api/services");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> services = (Map<String, Object>) body.get("Services");
        assertNotNull(services, "Services map must be present even when empty");
        assertTrue(services.isEmpty(), "Services map must be empty when no instances registered");
    }

    /**
     * jqwik Property 13: For any number of registered instances, GET /api/services
     * returns all of them grouped by serviceId, each with HealthStatus.
     *
     * <p><b>Validates: Requirements 4.1, 4.5</b>
     */
    @Property(tries = 20)
    void property13_allRegisteredInstancesAreGroupedByServiceId(
            @ForAll("serviceInstanceData") List<String[]> instanceData) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/services", new ServiceDiscoveryHandler(dataPlane));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            // Register all instances
            for (String[] data : instanceData) {
                dataPlane.getServiceRegistry().register(makeInstance(data[0], data[1]));
            }

            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/services"))
                    .GET()
                    .build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> services = (Map<String, Object>) body.get("Services");
            assertNotNull(services, "Services map must be present");

            // Verify each instance appears in the correct group
            for (String[] data : instanceData) {
                String svcId = data[0];
                String instId = data[1];
                assertTrue(services.containsKey(svcId),
                        "Service " + svcId + " must appear in response");

                @SuppressWarnings("unchecked")
                List<Object> instances = (List<Object>) services.get(svcId);
                boolean found = instances.stream().anyMatch(o -> {
                    @SuppressWarnings("unchecked")
                    Map<String, Object> m = (Map<String, Object>) o;
                    return instId.equals(m.get("InstanceId")) && m.containsKey("HealthStatus");
                });
                assertTrue(found, "Instance " + instId + " must appear under service " + svcId
                        + " with HealthStatus");
            }
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<List<String[]>> serviceInstanceData() {
        Arbitrary<String> serviceIds = Arbitraries.of("svc-alpha", "svc-beta", "svc-gamma");
        Arbitrary<String> instanceIds = Arbitraries.strings().alpha().ofMinLength(3).ofMaxLength(8)
                .map(s -> "inst-" + s);
        return Combinators.combine(serviceIds, instanceIds)
                .as((svc, inst) -> new String[]{svc, inst})
                .list().ofMinSize(1).ofMaxSize(5)
                .filter(list -> {
                    // Ensure unique instanceIds to avoid duplicate registration
                    long uniqueInstances = list.stream().map(a -> a[1]).distinct().count();
                    return uniqueInstances == list.size();
                });
    }

    // =========================================================================
    // Property 14: Service Discovery filtra corretamente por serviceId e instanceId
    // Validates: Requirements 4.2, 4.3
    // =========================================================================

    /**
     * Property 14: Service Discovery filtra corretamente por serviceId e instanceId
     *
     * <p>For any registered instance, GET /api/services/{serviceId} returns only
     * that service's instances, and GET /api/services/{serviceId}/instances/{instanceId}
     * returns the specific instance.
     *
     * <p><b>Validates: Requirements 4.2, 4.3</b>
     */
    @Test
    void property14_filterByServiceIdReturnsOnlyThatService() throws Exception {
        dataPlane.getServiceRegistry().register(makeInstance("svc-x", "inst-x1"));
        dataPlane.getServiceRegistry().register(makeInstance("svc-x", "inst-x2"));
        dataPlane.getServiceRegistry().register(makeInstance("svc-y", "inst-y1"));

        HttpResponse<String> response = get("/api/services/svc-x");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> services = (Map<String, Object>) body.get("Services");
        assertNotNull(services);
        assertTrue(services.containsKey("svc-x"), "svc-x must be present");
        assertFalse(services.containsKey("svc-y"), "svc-y must NOT be present");

        @SuppressWarnings("unchecked")
        List<Object> instances = (List<Object>) services.get("svc-x");
        assertEquals(2, instances.size(), "svc-x must have exactly 2 instances");
    }

    @Test
    void property14_filterByInstanceIdReturnsSpecificInstance() throws Exception {
        dataPlane.getServiceRegistry().register(makeInstance("svc-z", "inst-z1"));
        dataPlane.getServiceRegistry().register(makeInstance("svc-z", "inst-z2"));

        HttpResponse<String> response = get("/api/services/svc-z/instances/inst-z1");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> instance = (Map<String, Object>) body.get("Instance");
        assertNotNull(instance, "Instance must be present");
        assertEquals("svc-z",   instance.get("ServiceId"),  "ServiceId must match");
        assertEquals("inst-z1", instance.get("InstanceId"), "InstanceId must match");
        assertNotNull(instance.get("HealthStatus"), "HealthStatus must be present");
    }

    @Test
    void property14_unknownServiceIdReturns404() throws Exception {
        HttpResponse<String> response = get("/api/services/nonexistent-service");
        assertEquals(404, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present");
        assertEquals("ServiceNotFoundException", error.get("Code"));
    }

    @Test
    void property14_unknownInstanceIdReturns404() throws Exception {
        dataPlane.getServiceRegistry().register(makeInstance("svc-w", "inst-w1"));

        HttpResponse<String> response = get("/api/services/svc-w/instances/nonexistent-inst");
        assertEquals(404, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error, "Error object must be present");
        assertEquals("ServiceNotFoundException", error.get("Code"));
    }

    /**
     * jqwik Property 14: For any registered instance, filtering by serviceId returns
     * only that service's instances, and filtering by instanceId returns the exact instance.
     *
     * <p><b>Validates: Requirements 4.2, 4.3</b>
     */
    @Property(tries = 20)
    void property14_filterByServiceIdAndInstanceIdIsCorrect(
            @ForAll("distinctServiceInstances") List<String[]> instanceData) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/services", new ServiceDiscoveryHandler(dataPlane));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            for (String[] data : instanceData) {
                dataPlane.getServiceRegistry().register(makeInstance(data[0], data[1]));
            }

            HttpClient httpClient = HttpClient.newHttpClient();

            // Pick the first entry to verify filtering
            String targetSvc  = instanceData.get(0)[0];
            String targetInst = instanceData.get(0)[1];

            // Verify GET /api/services/{serviceId}
            HttpRequest svcRequest = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/services/" + targetSvc))
                    .GET().build();
            HttpResponse<String> svcResponse = httpClient.send(svcRequest, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, svcResponse.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> svcBody = parser.parseObject(svcResponse.body());
            @SuppressWarnings("unchecked")
            Map<String, Object> services = (Map<String, Object>) svcBody.get("Services");
            assertTrue(services.containsKey(targetSvc));
            assertEquals(1, services.size(), "Only the requested service must be returned");

            // Verify GET /api/services/{serviceId}/instances/{instanceId}
            HttpRequest instRequest = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort
                            + "/api/services/" + targetSvc + "/instances/" + targetInst))
                    .GET().build();
            HttpResponse<String> instResponse = httpClient.send(instRequest, HttpResponse.BodyHandlers.ofString());
            assertEquals(200, instResponse.statusCode());

            Map<String, Object> instBody = parser.parseObject(instResponse.body());
            @SuppressWarnings("unchecked")
            Map<String, Object> instance = (Map<String, Object>) instBody.get("Instance");
            assertNotNull(instance);
            assertEquals(targetSvc,  instance.get("ServiceId"));
            assertEquals(targetInst, instance.get("InstanceId"));
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<List<String[]>> distinctServiceInstances() {
        // Each entry has a unique serviceId so filtering returns exactly 1 service
        List<String[]> option1 = new ArrayList<>();
        option1.add(new String[]{"alpha-svc", "alpha-inst-1"});

        List<String[]> option2 = new ArrayList<>();
        option2.add(new String[]{"beta-svc", "beta-inst-1"});

        List<String[]> option3 = new ArrayList<>();
        option3.add(new String[]{"gamma-svc", "gamma-inst-1"});
        option3.add(new String[]{"delta-svc", "delta-inst-1"});

        @SuppressWarnings("unchecked")
        List<String[]>[] options = new List[]{option1, option2, option3};
        return Arbitraries.of(options);
    }

    // =========================================================================
    // Property 15: Métricas Golden Signals contêm todos os campos obrigatórios
    // Validates: Requirements 5.2, 5.5
    // =========================================================================

    /**
     * Property 15: Métricas Golden Signals contêm todos os campos obrigatórios
     *
     * <p>For any service with recorded metrics, GET /api/metrics/{serviceName} returns
     * all Golden Signal fields (Latency.P50, P95, P99; Traffic.Rate; Errors.Rate;
     * Saturation.P99; Timestamp).
     *
     * <p><b>Validates: Requirements 5.2, 5.5</b>
     */
    @Test
    void property15_goldenSignalsContainAllRequiredFields() throws Exception {
        // Record some metrics so the service appears in the repository
        dataPlane.getMetricsCollector().recordLatency("payment-service", 5.0);
        dataPlane.getMetricsCollector().recordRequest("payment-service");
        dataPlane.getMetricsCollector().recordError("payment-service", 500);
        dataPlane.getMetricsCollector().recordSaturation("payment-service", 0.5);

        // Also save to our separate metricsRepository so the handler can find it
        // (MetricsHandler uses the injected repository for listing, but getGoldenSignals
        //  goes through the DataPlane's MetricsCollector which uses its own repository)
        // We need to use the same repository — re-create the handler with the DataPlane's repo
        server.stop(0);
        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        // Record metrics on the new instance
        dataPlane.getMetricsCollector().recordLatency("payment-service", 5.0);
        dataPlane.getMetricsCollector().recordRequest("payment-service");
        dataPlane.getMetricsCollector().recordError("payment-service", 500);
        dataPlane.getMetricsCollector().recordSaturation("payment-service", 0.5);

        // Use a fresh repository that mirrors what the MetricsCollector has
        InMemoryMetricsRepository sharedRepo = new InMemoryMetricsRepository();
        dataPlane.getMetricsCollector().getGoldenSignals("payment-service")
                .ifPresent(gs -> sharedRepo.save("payment-service", gs));

        HttpServer freshServer = HttpServer.create(new InetSocketAddress(0), 0);
        int freshPort = freshServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/metrics", new MetricsHandler(dataPlane, sharedRepo));
        freshServer.createContext("/api/", dispatcher);
        freshServer.start();

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + freshPort + "/api/metrics/payment-service"))
                    .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> metrics = (Map<String, Object>) body.get("Metrics");
            assertNotNull(metrics, "Metrics object must be present");

            assertEquals("payment-service", metrics.get("ServiceName"));

            @SuppressWarnings("unchecked")
            Map<String, Object> latency = (Map<String, Object>) metrics.get("Latency");
            assertNotNull(latency, "Latency must be present");
            assertNotNull(latency.get("P50"), "Latency.P50 must be present");
            assertNotNull(latency.get("P95"), "Latency.P95 must be present");
            assertNotNull(latency.get("P99"), "Latency.P99 must be present");

            @SuppressWarnings("unchecked")
            Map<String, Object> traffic = (Map<String, Object>) metrics.get("Traffic");
            assertNotNull(traffic, "Traffic must be present");
            assertNotNull(traffic.get("Rate"), "Traffic.Rate must be present");

            @SuppressWarnings("unchecked")
            Map<String, Object> errors = (Map<String, Object>) metrics.get("Errors");
            assertNotNull(errors, "Errors must be present");
            assertNotNull(errors.get("Rate"), "Errors.Rate must be present");

            @SuppressWarnings("unchecked")
            Map<String, Object> saturation = (Map<String, Object>) metrics.get("Saturation");
            assertNotNull(saturation, "Saturation must be present");
            assertNotNull(saturation.get("P99"), "Saturation.P99 must be present");

            assertNotNull(metrics.get("Timestamp"), "Timestamp must be present");
        } finally {
            freshServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Test
    void property15_unknownServiceReturns404() throws Exception {
        HttpResponse<String> response = get("/api/metrics/nonexistent-service");
        assertEquals(404, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> body = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) body.get("Error");
        assertNotNull(error);
        assertEquals("MetricsNotFoundException", error.get("Code"));
    }

    @Test
    void property15_listMetricsReturnsServiceNames() throws Exception {
        // Use a fresh server with a repository that has known services
        server.stop(0);
        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        dataPlane.getMetricsCollector().recordLatency("svc-list-1", 1.0);
        dataPlane.getMetricsCollector().recordLatency("svc-list-2", 2.0);

        InMemoryMetricsRepository sharedRepo = new InMemoryMetricsRepository();
        dataPlane.getMetricsCollector().getGoldenSignals("svc-list-1")
                .ifPresent(gs -> sharedRepo.save("svc-list-1", gs));
        dataPlane.getMetricsCollector().getGoldenSignals("svc-list-2")
                .ifPresent(gs -> sharedRepo.save("svc-list-2", gs));

        HttpServer freshServer = HttpServer.create(new InetSocketAddress(0), 0);
        int freshPort = freshServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/metrics", new MetricsHandler(dataPlane, sharedRepo));
        freshServer.createContext("/api/", dispatcher);
        freshServer.start();

        try {
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + freshPort + "/api/metrics"))
                    .GET().build();
            HttpResponse<String> response = client.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            List<Object> services = (List<Object>) body.get("Services");
            assertNotNull(services, "Services list must be present");
            assertTrue(services.contains("svc-list-1"), "svc-list-1 must be in the list");
            assertTrue(services.contains("svc-list-2"), "svc-list-2 must be in the list");
        } finally {
            freshServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    /**
     * jqwik Property 15: For any service with recorded metrics, the Golden Signals
     * response always contains all required fields.
     *
     * <p><b>Validates: Requirements 5.2, 5.5</b>
     */
    @Property(tries = 15)
    void property15_goldenSignalsAlwaysContainAllFields(
            @ForAll("serviceNames") String serviceName) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        dataPlane.getMetricsCollector().recordLatency(serviceName, 10.0);
        dataPlane.getMetricsCollector().recordRequest(serviceName);
        dataPlane.getMetricsCollector().recordError(serviceName, 500);
        dataPlane.getMetricsCollector().recordSaturation(serviceName, 0.3);

        InMemoryMetricsRepository sharedRepo = new InMemoryMetricsRepository();
        dataPlane.getMetricsCollector().getGoldenSignals(serviceName)
                .ifPresent(gs -> sharedRepo.save(serviceName, gs));

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/metrics", new MetricsHandler(dataPlane, sharedRepo));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/metrics/" + serviceName))
                    .GET().build();
            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode(),
                    "Must return 200 for service with recorded metrics");

            JsonParser parser = new JsonParser();
            Map<String, Object> body = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> metrics = (Map<String, Object>) body.get("Metrics");
            assertNotNull(metrics, "Metrics must be present");

            // All Golden Signal fields must be present
            assertNotNull(metrics.get("Latency"),    "Latency must be present");
            assertNotNull(metrics.get("Traffic"),    "Traffic must be present");
            assertNotNull(metrics.get("Errors"),     "Errors must be present");
            assertNotNull(metrics.get("Saturation"), "Saturation must be present");
            assertNotNull(metrics.get("Timestamp"),  "Timestamp must be present");

            @SuppressWarnings("unchecked")
            Map<String, Object> latency = (Map<String, Object>) metrics.get("Latency");
            assertNotNull(latency.get("P50"), "Latency.P50 must be present");
            assertNotNull(latency.get("P95"), "Latency.P95 must be present");
            assertNotNull(latency.get("P99"), "Latency.P99 must be present");
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<String> serviceNames() {
        return Arbitraries.of("payment-service", "user-service", "order-service",
                "inventory-service", "notification-service");
    }
}

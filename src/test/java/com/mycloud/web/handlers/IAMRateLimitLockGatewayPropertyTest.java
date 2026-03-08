package com.mycloud.web.handlers;

import com.mycloud.core.policy.Effect;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.lock.LockResult;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.ratelimit.TierConfig;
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
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property tests for IAMHandler (Property 16), RateLimitHandler (Property 17),
 * LockHandler (Property 18), and GatewayHandler (Property 19).
 *
 * <p>Uses a real HttpServer on port 0 + HttpClient pattern.
 */
class IAMRateLimitLockGatewayPropertyTest {

    private HttpServer server;
    private HttpClient client;
    private int port;
    private DataPlane dataPlane;
    private InMemoryPolicyRepository policyRepository;
    private InMemoryLockRepository lockRepository;
    private InMemoryRouteConfigRepository routeConfigRepository;

    private static final Map<String, TierConfig> TIER_CONFIGS = Map.of(
            "free",     new TierConfig(100,  50,  20,  10),
            "standard", new TierConfig(500,  200, 100, 50),
            "premium",  new TierConfig(2000, 1000, 500, 200)
    );

    @BeforeEach
    void setUp() throws IOException {
        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        policyRepository = new InMemoryPolicyRepository();
        lockRepository = new InMemoryLockRepository();
        routeConfigRepository = new InMemoryRouteConfigRepository();

        server = HttpServer.create(new InetSocketAddress(0), 0);
        port = server.getAddress().getPort();
        client = HttpClient.newHttpClient();

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/iam",         new IAMHandler(dataPlane, policyRepository));
        dispatcher.register("/api/ratelimit",   new RateLimitHandler(dataPlane, TIER_CONFIGS));
        dispatcher.register("/api/locks",       new LockHandler(dataPlane, lockRepository));
        dispatcher.register("/api/gateway",     new GatewayHandler(dataPlane, routeConfigRepository));
        server.createContext("/api/", dispatcher);
        server.start();
    }

    @AfterEach
    void tearDown() {
        if (server != null) server.stop(0);
        DataPlaneTestHelper.resetInstance();
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private HttpResponse<String> get(String path) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .GET().build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    private HttpResponse<String> post(String path, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:" + port + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        return client.send(req, HttpResponse.BodyHandlers.ofString());
    }

    // =========================================================================
    // Property 16: Avaliação IAM retorna decisão válida
    // Validates: Requirements 6.3
    // =========================================================================

    /**
     * Property 16: Avaliação IAM retorna decisão válida
     *
     * <p>For any IAM evaluate request, the response contains Decision (ALLOW or DENY)
     * and Reason.
     *
     * <p><b>Validates: Requirements 6.3</b>
     */
    @Test
    void property16_iamEvaluateReturnsValidDecision() throws Exception {
        // Create a policy and attach it to a principal
        Policy policy = new Policy("pol-1", "TestPolicy", List.of(
                new PolicyStatement(Effect.ALLOW,
                        Set.of("s3:GetObject"),
                        Set.of("urn:mycloud:org1:acc1:s3:*"),
                        null)));
        policyRepository.save(policy);
        policyRepository.attachToPrincipal("pol-1", "user-1");

        String body = """
                {"PrincipalId":"user-1","Action":"s3:GetObject","ResourceUrn":"urn:mycloud:org1:acc1:s3:bucket1"}
                """;
        HttpResponse<String> response = post("/api/iam/evaluate", body);
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> authResult = (Map<String, Object>) responseBody.get("AuthorizationResult");
        assertNotNull(authResult, "AuthorizationResult must be present");

        String decision = (String) authResult.get("Decision");
        assertNotNull(decision, "Decision must be present");
        assertTrue(decision.equals("ALLOW") || decision.equals("DENY"),
                "Decision must be ALLOW or DENY, got: " + decision);

        assertNotNull(authResult.get("Reason"), "Reason must be present");
    }

    @Test
    void property16_iamEvaluateDenyWhenNoPolicyAttached() throws Exception {
        String body = """
                {"PrincipalId":"unknown-user","Action":"s3:GetObject","ResourceUrn":"urn:mycloud:org1:acc1:s3:bucket1"}
                """;
        HttpResponse<String> response = post("/api/iam/evaluate", body);
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> authResult = (Map<String, Object>) responseBody.get("AuthorizationResult");
        assertNotNull(authResult);
        assertEquals("DENY", authResult.get("Decision"),
                "Should DENY when no policy grants access");
    }

    @Test
    void property16_iamEvaluateInvalidUrnReturns400() throws Exception {
        String body = """
                {"PrincipalId":"user-1","Action":"s3:GetObject","ResourceUrn":"invalid-urn"}
                """;
        HttpResponse<String> response = post("/api/iam/evaluate", body);
        assertEquals(400, response.statusCode());
    }

    /**
     * jqwik Property 16: For any IAM evaluate request, the response always contains
     * Decision (ALLOW or DENY) and Reason.
     *
     * <p><b>Validates: Requirements 6.3</b>
     */
    @Property(tries = 15)
    void property16_iamEvaluateAlwaysReturnsDecisionAndReason(
            @ForAll("principalIds") String principalId,
            @ForAll("actions") String action) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();
        InMemoryPolicyRepository propPolicyRepo = new InMemoryPolicyRepository();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/iam", new IAMHandler(dataPlane, propPolicyRepo));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            String body = "{\"PrincipalId\":\"" + principalId + "\","
                    + "\"Action\":\"" + action + "\","
                    + "\"ResourceUrn\":\"urn:mycloud:org1:acc1:s3:bucket1\"}";

            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/iam/evaluate"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> responseBody = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> authResult = (Map<String, Object>) responseBody.get("AuthorizationResult");
            assertNotNull(authResult, "AuthorizationResult must be present");

            String decision = (String) authResult.get("Decision");
            assertNotNull(decision, "Decision must be present");
            assertTrue(decision.equals("ALLOW") || decision.equals("DENY"),
                    "Decision must be ALLOW or DENY");
            assertNotNull(authResult.get("Reason"), "Reason must be present");
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<String> principalIds() {
        return Arbitraries.of("user-1", "user-2", "admin", "service-account", "unknown-user");
    }

    @Provide
    Arbitrary<String> actions() {
        return Arbitraries.of("s3:GetObject", "s3:PutObject", "ec2:StartInstance",
                "iam:CreatePolicy", "rds:DescribeDBInstances");
    }

    // =========================================================================
    // Property 17: Rate limit check retorna resultado consistente
    // Validates: Requirements 7.2
    // =========================================================================

    /**
     * Property 17: Rate limit check retorna resultado consistente
     *
     * <p>For any rate limit check, the response contains Allowed (boolean),
     * Remaining (number), Limit (number), ResetAt (ISO-8601).
     *
     * <p><b>Validates: Requirements 7.2</b>
     */
    @Test
    void property17_rateLimitCheckReturnsConsistentResult() throws Exception {
        String body = """
                {"AccountId":"acc-1","ServiceName":"payment-service","Endpoint":"/api/pay","UserId":"user-1","Tier":"free","OrgId":"org-1"}
                """;
        HttpResponse<String> response = post("/api/ratelimit/check", body);
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> result = (Map<String, Object>) responseBody.get("RateLimitResult");
        assertNotNull(result, "RateLimitResult must be present");

        assertNotNull(result.get("Allowed"), "Allowed must be present");
        assertTrue(result.get("Allowed") instanceof Boolean, "Allowed must be boolean");

        assertNotNull(result.get("Remaining"), "Remaining must be present");
        assertTrue(result.get("Remaining") instanceof Number, "Remaining must be a number");

        assertNotNull(result.get("Limit"), "Limit must be present");
        assertTrue(result.get("Limit") instanceof Number, "Limit must be a number");

        String resetAt = (String) result.get("ResetAt");
        assertNotNull(resetAt, "ResetAt must be present");
        // Verify it's a valid ISO-8601 instant
        assertDoesNotThrow(() -> java.time.Instant.parse(resetAt),
                "ResetAt must be a valid ISO-8601 instant");
    }

    @Test
    void property17_rateLimitCheckInvalidTierReturns400() throws Exception {
        String body = """
                {"AccountId":"acc-1","ServiceName":"payment-service","Endpoint":"/api/pay","UserId":"user-1","Tier":"ultra","OrgId":"org-1"}
                """;
        HttpResponse<String> response = post("/api/ratelimit/check", body);
        assertEquals(400, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) responseBody.get("Error");
        assertNotNull(error);
        assertEquals("InvalidTierException", error.get("Code"));
    }

    @Test
    void property17_rateLimitTiersReturnsAllTiers() throws Exception {
        HttpResponse<String> response = get("/api/ratelimit/tiers");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> tiers = (Map<String, Object>) responseBody.get("Tiers");
        assertNotNull(tiers, "Tiers must be present");
        assertTrue(tiers.containsKey("free"), "free tier must be present");
        assertTrue(tiers.containsKey("standard"), "standard tier must be present");
        assertTrue(tiers.containsKey("premium"), "premium tier must be present");
    }

    /**
     * jqwik Property 17: For any valid rate limit check, the response always contains
     * all required fields with correct types.
     *
     * <p><b>Validates: Requirements 7.2</b>
     */
    @Property(tries = 15)
    void property17_rateLimitCheckAlwaysReturnsRequiredFields(
            @ForAll("tierNames") String tier) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/ratelimit", new RateLimitHandler(dataPlane, TIER_CONFIGS));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            String body = "{\"AccountId\":\"acc-1\",\"ServiceName\":\"svc\","
                    + "\"Endpoint\":\"/api/test\",\"UserId\":\"user-1\","
                    + "\"Tier\":\"" + tier + "\",\"OrgId\":\"org-1\"}";

            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/ratelimit/check"))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<String> response = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> responseBody = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> result = (Map<String, Object>) responseBody.get("RateLimitResult");
            assertNotNull(result, "RateLimitResult must be present");
            assertNotNull(result.get("Allowed"),   "Allowed must be present");
            assertNotNull(result.get("Remaining"), "Remaining must be present");
            assertNotNull(result.get("Limit"),     "Limit must be present");
            assertNotNull(result.get("ResetAt"),   "ResetAt must be present");

            // ResetAt must be valid ISO-8601
            assertDoesNotThrow(() -> java.time.Instant.parse((String) result.get("ResetAt")));
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<String> tierNames() {
        return Arbitraries.of("free", "standard", "premium");
    }

    // =========================================================================
    // Property 18: Lock state contém todos os campos obrigatórios
    // Validates: Requirements 8.1, 8.3
    // =========================================================================

    /**
     * Property 18: Lock state contém todos os campos obrigatórios
     *
     * <p>For any lock with an active lease, GET /api/locks/{lockKey} returns all
     * required fields: LockKey, Holder, FencingToken, ExpiresAt (ISO-8601),
     * CreatedAt (ISO-8601), IsExpired.
     *
     * <p><b>Validates: Requirements 8.1, 8.3</b>
     */
    @Test
    void property18_lockStateContainsAllRequiredFields() throws Exception {
        // Acquire a lock via LockManager
        LockResult lockResult = dataPlane.getLockManager().acquire("resource-xyz", "service-a", 60_000L);
        assertTrue(lockResult.acquired(), "Lock must be granted");

        // Also save to our test lockRepository so the handler can find it
        lockRepository.save(lockResult.lease());

        HttpResponse<String> response = get("/api/locks/resource-xyz");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> lock = (Map<String, Object>) responseBody.get("Lock");
        assertNotNull(lock, "Lock must be present");

        assertEquals("resource-xyz", lock.get("LockKey"), "LockKey must match");
        assertEquals("service-a", lock.get("Holder"), "Holder must match");
        assertNotNull(lock.get("FencingToken"), "FencingToken must be present");
        assertTrue(lock.get("FencingToken") instanceof Number, "FencingToken must be a number");

        String expiresAt = (String) lock.get("ExpiresAt");
        assertNotNull(expiresAt, "ExpiresAt must be present");
        assertDoesNotThrow(() -> java.time.Instant.parse(expiresAt),
                "ExpiresAt must be valid ISO-8601");

        String createdAt = (String) lock.get("CreatedAt");
        assertNotNull(createdAt, "CreatedAt must be present");
        assertDoesNotThrow(() -> java.time.Instant.parse(createdAt),
                "CreatedAt must be valid ISO-8601");

        assertNotNull(lock.get("IsExpired"), "IsExpired must be present");
        assertTrue(lock.get("IsExpired") instanceof Boolean, "IsExpired must be boolean");
        assertFalse((Boolean) lock.get("IsExpired"), "Lock must not be expired");
    }

    @Test
    void property18_lockNotFoundReturns404() throws Exception {
        HttpResponse<String> response = get("/api/locks/nonexistent-key");
        assertEquals(404, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) responseBody.get("Error");
        assertNotNull(error);
        assertEquals("LockNotFoundException", error.get("Code"));
    }

    /**
     * jqwik Property 18: For any lock with an active lease, the response always
     * contains all required fields with correct types.
     *
     * <p><b>Validates: Requirements 8.1, 8.3</b>
     */
    @Property(tries = 15)
    void property18_lockStateAlwaysContainsAllFields(
            @ForAll("lockKeys") String lockKey,
            @ForAll("holderIds") String holderId) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();
        InMemoryLockRepository propLockRepo = new InMemoryLockRepository();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/locks", new LockHandler(dataPlane, propLockRepo));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            LockResult lockResult = dataPlane.getLockManager().acquire(lockKey, holderId, 60_000L);
            assertTrue(lockResult.acquired(), "Lock must be granted");
            propLockRepo.save(lockResult.lease());

            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/locks/" + lockKey))
                    .GET().build();
            HttpResponse<String> response = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> responseBody = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            Map<String, Object> lock = (Map<String, Object>) responseBody.get("Lock");
            assertNotNull(lock, "Lock must be present");
            assertNotNull(lock.get("LockKey"),      "LockKey must be present");
            assertNotNull(lock.get("Holder"),       "Holder must be present");
            assertNotNull(lock.get("FencingToken"), "FencingToken must be present");
            assertNotNull(lock.get("ExpiresAt"),    "ExpiresAt must be present");
            assertNotNull(lock.get("CreatedAt"),    "CreatedAt must be present");
            assertNotNull(lock.get("IsExpired"),    "IsExpired must be present");

            // Timestamps must be valid ISO-8601
            assertDoesNotThrow(() -> java.time.Instant.parse((String) lock.get("ExpiresAt")));
            assertDoesNotThrow(() -> java.time.Instant.parse((String) lock.get("CreatedAt")));
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<String> lockKeys() {
        return Arbitraries.of("resource-a", "resource-b", "db-lock", "cache-lock", "file-lock");
    }

    @Provide
    Arbitrary<String> holderIds() {
        return Arbitraries.of("service-a", "service-b", "worker-1", "worker-2", "scheduler");
    }

    // =========================================================================
    // Property 19: Gateway routes retorna todas as rotas configuradas
    // Validates: Requirements 9.1
    // =========================================================================

    /**
     * Property 19: Gateway routes retorna todas as rotas configuradas
     *
     * <p>For any set of configured routes, GET /api/gateway/routes returns all of them.
     *
     * <p><b>Validates: Requirements 9.1</b>
     */
    @Test
    void property19_gatewayRoutesReturnsAllConfiguredRoutes() throws Exception {
        routeConfigRepository.save(new RouteConfig("/users", "GET", "user-service", "v1", Map.of()));
        routeConfigRepository.save(new RouteConfig("/orders", "POST", "order-service", "v2", Map.of()));

        HttpResponse<String> response = get("/api/gateway/routes");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        java.util.List<Object> routes = (java.util.List<Object>) responseBody.get("Routes");
        assertNotNull(routes, "Routes must be present");
        assertEquals(2, routes.size(), "Must return all 2 configured routes");

        // Each route must have required fields
        for (Object routeObj : routes) {
            @SuppressWarnings("unchecked")
            Map<String, Object> route = (Map<String, Object>) routeObj;
            assertNotNull(route.get("Path"),          "Path must be present");
            assertNotNull(route.get("Method"),        "Method must be present");
            assertNotNull(route.get("TargetService"), "TargetService must be present");
        }
    }

    @Test
    void property19_gatewayRoutesEmptyWhenNoneConfigured() throws Exception {
        HttpResponse<String> response = get("/api/gateway/routes");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        java.util.List<Object> routes = (java.util.List<Object>) responseBody.get("Routes");
        assertNotNull(routes, "Routes must be present");
        assertTrue(routes.isEmpty(), "Routes must be empty when none configured");
    }

    @Test
    void property19_gatewayRoutesByPathReturnsFilteredRoutes() throws Exception {
        routeConfigRepository.save(new RouteConfig("/users", "GET", "user-service", "v1", Map.of()));
        routeConfigRepository.save(new RouteConfig("/users", "POST", "user-service", "v1", Map.of()));
        routeConfigRepository.save(new RouteConfig("/orders", "GET", "order-service", "v2", Map.of()));

        HttpResponse<String> response = get("/api/gateway/routes/users");
        assertEquals(200, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        java.util.List<Object> routes = (java.util.List<Object>) responseBody.get("Routes");
        assertNotNull(routes, "Routes must be present");
        assertEquals(2, routes.size(), "Must return only routes for /users path");
    }

    @Test
    void property19_gatewayRoutesUnknownPathReturns404() throws Exception {
        HttpResponse<String> response = get("/api/gateway/routes/nonexistent");
        assertEquals(404, response.statusCode());

        JsonParser parser = new JsonParser();
        Map<String, Object> responseBody = parser.parseObject(response.body());

        @SuppressWarnings("unchecked")
        Map<String, Object> error = (Map<String, Object>) responseBody.get("Error");
        assertNotNull(error);
        assertEquals("RouteNotFoundException", error.get("Code"));
    }

    /**
     * jqwik Property 19: For any set of configured routes, GET /api/gateway/routes
     * returns all of them with required fields.
     *
     * <p><b>Validates: Requirements 9.1</b>
     */
    @Property(tries = 15)
    void property19_gatewayRoutesAlwaysReturnsAllConfiguredRoutes(
            @ForAll("routeConfigs") java.util.List<String[]> routeData) throws Exception {

        DataPlaneTestHelper.resetInstance();
        dataPlane = DataPlaneFactory.createAndInitialize();
        InMemoryRouteConfigRepository propRouteRepo = new InMemoryRouteConfigRepository();

        HttpServer propServer = HttpServer.create(new InetSocketAddress(0), 0);
        int propPort = propServer.getAddress().getPort();
        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/gateway", new GatewayHandler(dataPlane, propRouteRepo));
        propServer.createContext("/api/", dispatcher);
        propServer.start();

        try {
            for (String[] data : routeData) {
                propRouteRepo.save(new RouteConfig(data[0], data[1], data[2], "v1", Map.of()));
            }

            HttpClient httpClient = HttpClient.newHttpClient();
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + propPort + "/api/gateway/routes"))
                    .GET().build();
            HttpResponse<String> response = httpClient.send(req, HttpResponse.BodyHandlers.ofString());

            assertEquals(200, response.statusCode());

            JsonParser parser = new JsonParser();
            Map<String, Object> responseBody = parser.parseObject(response.body());

            @SuppressWarnings("unchecked")
            java.util.List<Object> routes = (java.util.List<Object>) responseBody.get("Routes");
            assertNotNull(routes, "Routes must be present");
            assertEquals(routeData.size(), routes.size(),
                    "Must return all " + routeData.size() + " configured routes");

            for (Object routeObj : routes) {
                @SuppressWarnings("unchecked")
                Map<String, Object> route = (Map<String, Object>) routeObj;
                assertNotNull(route.get("Path"),          "Path must be present");
                assertNotNull(route.get("Method"),        "Method must be present");
                assertNotNull(route.get("TargetService"), "TargetService must be present");
            }
        } finally {
            propServer.stop(0);
            DataPlaneTestHelper.resetInstance();
        }
    }

    @Provide
    Arbitrary<java.util.List<String[]>> routeConfigs() {
        // Use distinct path+method combos to avoid overwriting
        java.util.List<String[]> option1 = new java.util.ArrayList<>();
        option1.add(new String[]{"/users", "GET", "user-service"});

        java.util.List<String[]> option2 = new java.util.ArrayList<>();
        option2.add(new String[]{"/orders", "GET", "order-service"});
        option2.add(new String[]{"/orders", "POST", "order-service"});

        java.util.List<String[]> option3 = new java.util.ArrayList<>();
        option3.add(new String[]{"/payments", "GET", "payment-service"});
        option3.add(new String[]{"/payments", "POST", "payment-service"});
        option3.add(new String[]{"/inventory", "GET", "inventory-service"});

        @SuppressWarnings("unchecked")
        java.util.List<String[]>[] options = new java.util.List[]{option1, option2, option3};
        return Arbitraries.of(options);
    }
}

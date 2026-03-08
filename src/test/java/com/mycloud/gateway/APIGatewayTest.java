package com.mycloud.gateway;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.RoundRobinStrategy;
import com.mycloud.core.policy.Effect;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.gateway.filters.AuthenticationFilter;
import com.mycloud.gateway.filters.AuthorizationFilter;
import com.mycloud.gateway.filters.RateLimitFilter;
import com.mycloud.gateway.filters.RoutingFilter;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.APIGateway;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.ratelimit.RateLimitResult;
import com.mycloud.ratelimit.RateLimiter;
import com.mycloud.ratelimit.RateLimitStrategy;
import com.mycloud.ratelimit.TierConfig;
import com.mycloud.ratelimit.TokenBucketStrategy;
import com.mycloud.ratelimit.repository.InMemoryRateLimitStateRepository;
import com.mycloud.security.auth.JWT;
import com.mycloud.security.auth.JWTCodec;
import com.mycloud.security.auth.JWTHeader;
import com.mycloud.security.auth.JWTPayload;
import com.mycloud.security.auth.TokenBlacklist;
import com.mycloud.security.auth.TokenValidator;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.security.repository.InMemoryRevokedTokenRepository;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link APIGateway} and {@link FilterChain}.
 *
 * <p>Validates Requirements: 8.1, 8.2, 8.3, 8.4, 8.5, 8.6, 8.7, 8.8, 8.9
 */
class APIGatewayTest {

    // ── Constants ─────────────────────────────────────────────────────────────

    private static final byte[] SIGNING_KEY =
            "test-signing-key-32-bytes-long!!".getBytes(StandardCharsets.UTF_8);
    private static final String ORG_ID     = "org-1";
    private static final String ACCOUNT_ID = "acc-1";
    private static final String USER_ID    = "user-alice";
    private static final String SERVICE    = "users";

    // ── Token helpers ─────────────────────────────────────────────────────────

    private String validToken(Set<String> roles) {
        long now = System.currentTimeMillis() / 1000L;
        JWTPayload payload = new JWTPayload(
                USER_ID, "mycloud", ORG_ID, ACCOUNT_ID,
                roles, now, now + 3600L, UUID.randomUUID().toString());
        JWT jwt = new JWT(JWTHeader.hs256(), payload, new byte[0]);
        return JWTCodec.encode(jwt, SIGNING_KEY);
    }

    private String expiredToken() {
        long now = System.currentTimeMillis() / 1000L;
        JWTPayload payload = new JWTPayload(
                USER_ID, "mycloud", ORG_ID, ACCOUNT_ID,
                Set.of("admin"), now - 7200L, now - 1L, UUID.randomUUID().toString());
        JWT jwt = new JWT(JWTHeader.hs256(), payload, new byte[0]);
        return JWTCodec.encode(jwt, SIGNING_KEY);
    }

    // ── Request helpers ───────────────────────────────────────────────────────

    private GatewayRequest requestWithToken(String method, String path, String token) {
        Map<String, String> headers = token != null
                ? Map.of("Authorization", "Bearer " + token)
                : Collections.emptyMap();
        return new GatewayRequest(method, path, headers, null);
    }

    private GatewayRequest requestWithoutAuth(String method, String path) {
        return new GatewayRequest(method, path, Collections.emptyMap(), null);
    }

    // ── Infrastructure helpers ────────────────────────────────────────────────

    private RouteTable routeTableWith(String path, String method, String targetService) {
        RouteTable table = new RouteTable(new InMemoryRouteConfigRepository());
        table.register(new RouteConfig(path, method, targetService, null, Collections.emptyMap()));
        return table;
    }

    private TokenValidator tokenValidator() {
        TokenBlacklist blacklist = new TokenBlacklist(new InMemoryRevokedTokenRepository());
        return new TokenValidator(SIGNING_KEY, blacklist);
    }

    /** PEP backed by an allow-all policy for USER_ID. */
    private PolicyEnforcementPoint allowAllPep() {
        InMemoryPolicyRepository repo = new InMemoryPolicyRepository();
        PolicyStatement allowAll = new PolicyStatement(Effect.ALLOW, Set.of("*"), Set.of("*"), null);
        Policy policy = new Policy("allow-all", "Allow All", List.of(allowAll));
        repo.save(policy);
        repo.attachToPrincipal(policy.getId(), USER_ID);
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(repo);
        return new PolicyEnforcementPoint(pdp);
    }

    /** PEP backed by no policies → deny-by-default. */
    private PolicyEnforcementPoint denyAllPep() {
        InMemoryPolicyRepository repo = new InMemoryPolicyRepository();
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(repo);
        return new PolicyEnforcementPoint(pdp);
    }

    /** RateLimiter with a large capacity — will not reject requests. */
    private RateLimiter generousRateLimiter() {
        TierConfig tier = new TierConfig(10_000, 10_000, 10_000, 10_000);
        return new RateLimiter(
                new TokenBucketStrategy(10_000, 10_000.0),
                new InMemoryRateLimitStateRepository(),
                Map.of("free", tier));
    }

    /**
     * RateLimiter stub that always rejects (simulates exhausted bucket).
     * Uses a custom strategy that always returns allowed=false.
     */
    private RateLimiter alwaysRejectingRateLimiter() {
        RateLimitStrategy alwaysReject = new RateLimitStrategy() {
            @Override
            public RateLimitResult tryConsume(String key, int tokens) {
                return new RateLimitResult(false, 1, 0, System.currentTimeMillis() + 60_000L);
            }
            @Override
            public void reset(String key) {}
        };
        TierConfig tier = new TierConfig(1, 1, 1, 1);
        return new RateLimiter(alwaysReject, new InMemoryRateLimitStateRepository(), Map.of("free", tier));
    }

    private LoadBalancer loadBalancerWith(String serviceId) {
        ServiceInstance inst = new ServiceInstance(
                serviceId, serviceId + "-inst-1",
                "localhost", 8080, "1.0.0", "/healthz",
                Collections.emptyMap(), HealthStatus.HEALTHY);
        ServiceRegistry registry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000);
        registry.register(inst);
        return new LoadBalancer(registry, new RoundRobinStrategy());
    }

    private LoadBalancer emptyLoadBalancer() {
        ServiceRegistry registry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000);
        return new LoadBalancer(registry, new RoundRobinStrategy());
    }

    private APIGateway fullGateway(
            TokenValidator tv,
            PolicyEnforcementPoint pep,
            RateLimiter rl,
            LoadBalancer lb,
            RouteTable routeTable) {
        List<GatewayFilter> filters = List.of(
                new AuthenticationFilter(tv),
                new AuthorizationFilter(pep),
                new RateLimitFilter(rl, SERVICE),
                new RoutingFilter(lb));
        return new APIGateway(filters, routeTable);
    }

    // =========================================================================
    // Req 8.1 — APIGateway as single entry point
    // =========================================================================

    @Nested
    @DisplayName("Req 8.1 — APIGateway as single entry point")
    class SingleEntryPointTests {

        @Test
        @DisplayName("handle always returns a non-null response")
        void handleAlwaysReturnsNonNullResponse() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotNull(response);
        }

        @Test
        @DisplayName("handle returns 404 when no route matches the path")
        void handleReturns404WhenNoRouteMatches() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/no-such-path", validToken(Set.of())));

            assertEquals(404, response.getStatusCode());
        }

        @Test
        @DisplayName("handle rejects null request with NullPointerException")
        void handleRejectsNullRequest() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            assertThrows(NullPointerException.class, () -> gateway.handle(null));
        }
    }

    // =========================================================================
    // Req 8.2 — Route resolution by path and HTTP method
    // =========================================================================

    @Nested
    @DisplayName("Req 8.2 — Route resolution by path and HTTP method")
    class RouteResolutionTests {

        @Test
        @DisplayName("GET /users resolves and passes through the pipeline")
        void getRequestResolvesAndPassesThroughPipeline() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotEquals(404, response.getStatusCode());
        }

        @Test
        @DisplayName("POST /users returns 404 when only GET is registered")
        void postReturns404WhenOnlyGetRegistered() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("POST", "/users", validToken(Set.of("admin"))));

            assertEquals(404, response.getStatusCode());
        }

        @Test
        @DisplayName("wildcard method '*' matches GET, POST and DELETE")
        void wildcardMethodMatchesAnyHttpMethod() {
            RouteTable table = routeTableWith("/items", "*", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            String token = validToken(Set.of("admin"));
            assertNotEquals(404, gateway.handle(requestWithToken("GET",    "/items", token)).getStatusCode());
            assertNotEquals(404, gateway.handle(requestWithToken("POST",   "/items", token)).getStatusCode());
            assertNotEquals(404, gateway.handle(requestWithToken("DELETE", "/items", token)).getStatusCode());
        }

        @Test
        @DisplayName("RouteConfig is stored as request attribute ATTR_ROUTE_CONFIG")
        void routeConfigStoredAsRequestAttribute() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            // Minimal filter that captures the attribute and terminates the chain
            RouteConfig[] captured = {null};
            GatewayFilter capturingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    captured[0] = (RouteConfig) req.getAttribute(APIGateway.ATTR_ROUTE_CONFIG);
                    res.setStatusCode(200);
                }
                @Override
                public int getOrder() { return 1; }
            };

            APIGateway gateway = new APIGateway(List.of(capturingFilter), table);
            gateway.handle(new GatewayRequest("GET", "/users", Collections.emptyMap(), null));

            assertNotNull(captured[0]);
            assertEquals("/users", captured[0].path());
            assertEquals(SERVICE, captured[0].targetService());
        }
    }

    // =========================================================================
    // Req 8.3 / 8.4 — Authentication: 401 on missing or invalid JWT
    // =========================================================================

    @Nested
    @DisplayName("Req 8.3 / 8.4 — Authentication filter")
    class AuthenticationFilterTests {

        @Test
        @DisplayName("Req 8.4 — missing Authorization header returns 401")
        void missingAuthorizationHeaderReturns401() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(requestWithoutAuth("GET", "/users"));

            assertEquals(401, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.4 — malformed Authorization header (no Bearer prefix) returns 401")
        void malformedAuthorizationHeaderReturns401() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayRequest request = new GatewayRequest(
                    "GET", "/users", Map.of("Authorization", "Basic dXNlcjpwYXNz"), null);
            GatewayResponse response = gateway.handle(request);

            assertEquals(401, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.4 — expired JWT returns 401")
        void expiredJwtReturns401() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", expiredToken()));

            assertEquals(401, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.4 — token signed with wrong key returns 401")
        void tokenSignedWithWrongKeyReturns401() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            byte[] wrongKey = "wrong-signing-key-32-bytes-long!".getBytes(StandardCharsets.UTF_8);
            long now = System.currentTimeMillis() / 1000L;
            JWTPayload payload = new JWTPayload(
                    USER_ID, "mycloud", ORG_ID, ACCOUNT_ID,
                    Set.of("admin"), now, now + 3600L, UUID.randomUUID().toString());
            JWT jwt = new JWT(JWTHeader.hs256(), payload, new byte[0]);
            String tokenWithWrongKey = JWTCodec.encode(jwt, wrongKey);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", tokenWithWrongKey));

            assertEquals(401, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.3 — valid JWT passes authentication and proceeds to next filter")
        void validJwtPassesAuthentication() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotEquals(401, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.3 — validated JWT payload is stored as request attribute")
        void validatedJwtPayloadStoredAsAttribute() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            JWTPayload[] captured = {null};
            GatewayFilter capturingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    captured[0] = (JWTPayload) req.getAttribute(AuthenticationFilter.ATTR_JWT_PAYLOAD);
                    res.setStatusCode(200);
                }
                @Override
                public int getOrder() { return 15; } // runs after AuthenticationFilter (order=10)
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()), capturingFilter),
                    table);

            gateway.handle(requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotNull(captured[0]);
            assertEquals(USER_ID, captured[0].getSub());
        }
    }

    // =========================================================================
    // Req 8.5 / 8.6 — Authorization: 403 on denied access
    // =========================================================================

    @Nested
    @DisplayName("Req 8.5 / 8.6 — Authorization filter")
    class AuthorizationFilterTests {

        @Test
        @DisplayName("Req 8.6 — PEP deny returns 403")
        void pepDenyReturns403() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), denyAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(403, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.5 — PEP allow proceeds past authorization")
        void pepAllowProceedsPastAuthorization() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotEquals(403, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.6 — 403 is returned without forwarding to downstream service")
        void forbiddenResponseDoesNotReachDownstreamService() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            // A downstream filter that would set a marker if reached
            boolean[] downstreamReached = {false};
            GatewayFilter downstreamMarker = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    downstreamReached[0] = true;
                }
                @Override
                public int getOrder() { return 25; } // after AuthzFilter (order=20)
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()),
                            new AuthorizationFilter(denyAllPep()),
                            downstreamMarker),
                    table);

            gateway.handle(requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertFalse(downstreamReached[0], "Downstream filter must not be reached after 403");
        }
    }

    // =========================================================================
    // Req 8.7 — Rate limiting: 429 on exceeded limit
    // =========================================================================

    @Nested
    @DisplayName("Req 8.7 — Rate limit filter")
    class RateLimitFilterTests {

        @Test
        @DisplayName("Req 8.7 — exhausted rate limit returns 429")
        void exhaustedRateLimitReturns429() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), alwaysRejectingRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(429, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.7 — rate limit headers are always present in the response")
        void rateLimitHeadersAlwaysPresentInResponse() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotNull(response.getHeaders().get("X-RateLimit-Limit"),
                    "X-RateLimit-Limit header must be present");
            assertNotNull(response.getHeaders().get("X-RateLimit-Remaining"),
                    "X-RateLimit-Remaining header must be present");
            assertNotNull(response.getHeaders().get("X-RateLimit-Reset"),
                    "X-RateLimit-Reset header must be present");
        }

        @Test
        @DisplayName("Req 8.7 — rate limit headers present even when 429 is returned")
        void rateLimitHeadersPresentOn429() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), alwaysRejectingRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(429, response.getStatusCode());
            assertNotNull(response.getHeaders().get("X-RateLimit-Limit"));
            assertNotNull(response.getHeaders().get("X-RateLimit-Remaining"));
            assertNotNull(response.getHeaders().get("X-RateLimit-Reset"));
        }

        @Test
        @DisplayName("Req 8.7 — 429 is returned without forwarding to downstream service")
        void rateLimitedResponseDoesNotReachDownstreamService() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            boolean[] downstreamReached = {false};
            GatewayFilter downstreamMarker = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    downstreamReached[0] = true;
                }
                @Override
                public int getOrder() { return 35; } // after RateLimitFilter (order=30)
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()),
                            new AuthorizationFilter(allowAllPep()),
                            new RateLimitFilter(alwaysRejectingRateLimiter(), SERVICE),
                            downstreamMarker),
                    table);

            gateway.handle(requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertFalse(downstreamReached[0], "Downstream filter must not be reached after 429");
        }
    }

    // =========================================================================
    // Req 8.8 — Routing: forward to LoadBalancer after all checks pass
    // =========================================================================

    @Nested
    @DisplayName("Req 8.8 — Routing filter")
    class RoutingFilterTests {

        @Test
        @DisplayName("Req 8.8 — request passing all checks is routed to a service instance")
        void requestPassingAllChecksIsRouted() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(200, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.8 — no healthy instance returns 503")
        void noHealthyInstanceReturns503() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    emptyLoadBalancer(), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(503, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.8 — selected ServiceInstance is stored as request attribute")
        void selectedInstanceStoredAsRequestAttribute() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            ServiceInstance[] captured = {null};
            GatewayFilter capturingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    captured[0] = (ServiceInstance) req.getAttribute(RoutingFilter.ATTR_TARGET_INSTANCE);
                    res.setStatusCode(200);
                }
                @Override
                public int getOrder() { return 45; } // after RoutingFilter (order=40)
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()),
                            new AuthorizationFilter(allowAllPep()),
                            new RateLimitFilter(generousRateLimiter(), SERVICE),
                            new RoutingFilter(loadBalancerWith(SERVICE)),
                            capturingFilter),
                    table);

            gateway.handle(requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertNotNull(captured[0], "Target instance must be stored as attribute");
            assertEquals(SERVICE, captured[0].serviceId());
        }
    }

    // =========================================================================
    // Req 8.9 — API versioning via path prefix /v1/, /v2/
    // =========================================================================

    @Nested
    @DisplayName("Req 8.9 — API versioning via path prefix")
    class ApiVersioningTests {

        @Test
        @DisplayName("Req 8.9 — /v1/users resolves to the same route as /users")
        void v1PrefixResolvesToUsersRoute() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/v1/users", validToken(Set.of("admin"))));

            assertNotEquals(404, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.9 — /v2/users resolves to the same route as /users")
        void v2PrefixResolvesToUsersRoute() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/v2/users", validToken(Set.of("admin"))));

            assertNotEquals(404, response.getStatusCode());
        }

        @Test
        @DisplayName("Req 8.9 — version is extracted and stored in RouteConfig")
        void versionExtractedAndStoredInRouteConfig() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            RouteConfig[] captured = {null};
            GatewayFilter capturingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    captured[0] = (RouteConfig) req.getAttribute(APIGateway.ATTR_ROUTE_CONFIG);
                    res.setStatusCode(200);
                }
                @Override
                public int getOrder() { return 1; }
            };

            APIGateway gateway = new APIGateway(List.of(capturingFilter), table);
            gateway.handle(new GatewayRequest("GET", "/v1/users", Collections.emptyMap(), null));

            assertNotNull(captured[0]);
            assertEquals("v1", captured[0].version());
        }

        @Test
        @DisplayName("Req 8.9 — /v3/orders resolves to orders route with version v3")
        void v3PrefixResolvesWithCorrectVersion() {
            RouteTable table = routeTableWith("/orders", "GET", "orders-service");

            RouteConfig[] captured = {null};
            GatewayFilter capturingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    captured[0] = (RouteConfig) req.getAttribute(APIGateway.ATTR_ROUTE_CONFIG);
                    res.setStatusCode(200);
                }
                @Override
                public int getOrder() { return 1; }
            };

            APIGateway gateway = new APIGateway(List.of(capturingFilter), table);
            gateway.handle(new GatewayRequest("GET", "/v3/orders", Collections.emptyMap(), null));

            assertNotNull(captured[0]);
            assertEquals("v3", captured[0].version());
            assertEquals("orders-service", captured[0].targetService());
        }

        @Test
        @DisplayName("Req 8.9 — unversioned path has null version in RouteConfig")
        void unversionedPathHasNullVersion() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            RouteConfig[] captured = {null};
            GatewayFilter capturingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    captured[0] = (RouteConfig) req.getAttribute(APIGateway.ATTR_ROUTE_CONFIG);
                    res.setStatusCode(200);
                }
                @Override
                public int getOrder() { return 1; }
            };

            APIGateway gateway = new APIGateway(List.of(capturingFilter), table);
            gateway.handle(new GatewayRequest("GET", "/users", Collections.emptyMap(), null));

            assertNotNull(captured[0]);
            assertNull(captured[0].version());
        }
    }

    // =========================================================================
    // Full pipeline integration: happy path and rejection at each stage
    // =========================================================================

    @Nested
    @DisplayName("Full pipeline — happy path and rejection at each stage")
    class FullPipelineTests {

        @Test
        @DisplayName("Happy path: auth → authz → rate limit → routing all pass → 200")
        void happyPathAllFiltersPass() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);
            APIGateway gateway = fullGateway(
                    tokenValidator(), allowAllPep(), generousRateLimiter(),
                    loadBalancerWith(SERVICE), table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(200, response.getStatusCode());
        }

        @Test
        @DisplayName("Pipeline stops at 401 — authz and rate limit filters are not invoked")
        void pipelineStopsAt401() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            boolean[] authzReached = {false};
            boolean[] rateLimitReached = {false};

            GatewayFilter trackingAuthz = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain)
                        throws GatewayException {
                    authzReached[0] = true;
                    chain.doFilter(req, res);
                }
                @Override
                public int getOrder() { return 20; }
            };

            GatewayFilter trackingRateLimit = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain)
                        throws GatewayException {
                    rateLimitReached[0] = true;
                    chain.doFilter(req, res);
                }
                @Override
                public int getOrder() { return 30; }
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()),
                            trackingAuthz,
                            trackingRateLimit),
                    table);

            GatewayResponse response = gateway.handle(requestWithoutAuth("GET", "/users"));

            assertEquals(401, response.getStatusCode());
            assertFalse(authzReached[0], "AuthzFilter must not be reached after 401");
            assertFalse(rateLimitReached[0], "RateLimitFilter must not be reached after 401");
        }

        @Test
        @DisplayName("Pipeline stops at 403 — rate limit and routing filters are not invoked")
        void pipelineStopsAt403() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            boolean[] rateLimitReached = {false};
            boolean[] routingReached = {false};

            GatewayFilter trackingRateLimit = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain)
                        throws GatewayException {
                    rateLimitReached[0] = true;
                    chain.doFilter(req, res);
                }
                @Override
                public int getOrder() { return 30; }
            };

            GatewayFilter trackingRouting = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    routingReached[0] = true;
                }
                @Override
                public int getOrder() { return 40; }
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()),
                            new AuthorizationFilter(denyAllPep()),
                            trackingRateLimit,
                            trackingRouting),
                    table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(403, response.getStatusCode());
            assertFalse(rateLimitReached[0], "RateLimitFilter must not be reached after 403");
            assertFalse(routingReached[0], "RoutingFilter must not be reached after 403");
        }

        @Test
        @DisplayName("Pipeline stops at 429 — routing filter is not invoked")
        void pipelineStopsAt429() {
            RouteTable table = routeTableWith("/users", "GET", SERVICE);

            boolean[] routingReached = {false};
            GatewayFilter trackingRouting = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    routingReached[0] = true;
                }
                @Override
                public int getOrder() { return 40; }
            };

            APIGateway gateway = new APIGateway(
                    List.of(new AuthenticationFilter(tokenValidator()),
                            new AuthorizationFilter(allowAllPep()),
                            new RateLimitFilter(alwaysRejectingRateLimiter(), SERVICE),
                            trackingRouting),
                    table);

            GatewayResponse response = gateway.handle(
                    requestWithToken("GET", "/users", validToken(Set.of("admin"))));

            assertEquals(429, response.getStatusCode());
            assertFalse(routingReached[0], "RoutingFilter must not be reached after 429");
        }
    }

    // =========================================================================
    // FilterChain — ordering and execution
    // =========================================================================

    @Nested
    @DisplayName("FilterChain — ordering and execution")
    class FilterChainTests {

        @Test
        @DisplayName("Filters execute in ascending order of getOrder()")
        void filtersExecuteInAscendingOrder() {
            List<Integer> executionOrder = new java.util.ArrayList<>();

            GatewayFilter filterOrder30 = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain)
                        throws GatewayException {
                    executionOrder.add(30);
                    chain.doFilter(req, res);
                }
                @Override
                public int getOrder() { return 30; }
            };

            GatewayFilter filterOrder10 = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain)
                        throws GatewayException {
                    executionOrder.add(10);
                    chain.doFilter(req, res);
                }
                @Override
                public int getOrder() { return 10; }
            };

            GatewayFilter filterOrder20 = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain)
                        throws GatewayException {
                    executionOrder.add(20);
                    chain.doFilter(req, res);
                }
                @Override
                public int getOrder() { return 20; }
            };

            // Intentionally pass filters out of order — chain must sort them
            FilterChain chain = new FilterChain(List.of(filterOrder30, filterOrder10, filterOrder20));
            GatewayRequest req = new GatewayRequest("GET", "/", Collections.emptyMap(), null);
            GatewayResponse res = new GatewayResponse();

            assertDoesNotThrow(() -> chain.doFilter(req, res));
            assertEquals(List.of(10, 20, 30), executionOrder);
        }

        @Test
        @DisplayName("FilterChain with no filters does nothing and leaves response unchanged")
        void emptyChainDoesNothing() {
            FilterChain chain = new FilterChain(Collections.emptyList());
            GatewayRequest req = new GatewayRequest("GET", "/", Collections.emptyMap(), null);
            GatewayResponse res = new GatewayResponse();

            assertDoesNotThrow(() -> chain.doFilter(req, res));
            assertEquals(200, res.getStatusCode()); // default status unchanged
        }

        @Test
        @DisplayName("FilterChain stops when a filter does not call chain.doFilter()")
        void chainStopsWhenFilterDoesNotDelegate() {
            boolean[] secondFilterReached = {false};

            GatewayFilter terminatingFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    res.setStatusCode(401); // terminates without calling chain
                }
                @Override
                public int getOrder() { return 1; }
            };

            GatewayFilter secondFilter = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {
                    secondFilterReached[0] = true;
                }
                @Override
                public int getOrder() { return 2; }
            };

            FilterChain chain = new FilterChain(List.of(terminatingFilter, secondFilter));
            GatewayRequest req = new GatewayRequest("GET", "/", Collections.emptyMap(), null);
            GatewayResponse res = new GatewayResponse();

            assertDoesNotThrow(() -> chain.doFilter(req, res));
            assertEquals(401, res.getStatusCode());
            assertFalse(secondFilterReached[0]);
        }

        @Test
        @DisplayName("FilterChain rejects null filters list")
        void filterChainRejectsNullFiltersList() {
            assertThrows(NullPointerException.class, () -> new FilterChain(null));
        }

        @Test
        @DisplayName("getFilters returns filters sorted by order")
        void getFiltersReturnsSortedFilters() {
            GatewayFilter f1 = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {}
                @Override
                public int getOrder() { return 20; }
            };
            GatewayFilter f2 = new GatewayFilter() {
                @Override
                public void doFilter(GatewayRequest req, GatewayResponse res, FilterChain chain) {}
                @Override
                public int getOrder() { return 10; }
            };

            FilterChain chain = new FilterChain(List.of(f1, f2));
            List<GatewayFilter> filters = chain.getFilters();

            assertEquals(10, filters.get(0).getOrder());
            assertEquals(20, filters.get(1).getOrder());
        }
    }
}

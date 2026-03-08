package com.mycloud.service;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.RoundRobinStrategy;
import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.core.repository.InMemoryServicePrincipalRepository;
import com.mycloud.core.repository.InMemoryUserRepository;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.gateway.filters.AuthenticationFilter;
import com.mycloud.gateway.filters.AuthorizationFilter;
import com.mycloud.gateway.filters.RateLimitFilter;
import com.mycloud.gateway.filters.RoutingFilter;
import com.mycloud.gateway.filters.VpcEnforcementFilter;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.APIGateway;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.SLOEvaluator;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.ratelimit.RateLimiter;
import com.mycloud.ratelimit.TierConfig;
import com.mycloud.ratelimit.TokenBucketStrategy;
import com.mycloud.ratelimit.repository.InMemoryRateLimitStateRepository;
import com.mycloud.security.auth.AuthenticationService;
import com.mycloud.security.auth.TokenBlacklist;
import com.mycloud.security.auth.TokenValidator;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.security.interservice.CertificateManager;
import com.mycloud.security.interservice.InterServiceAuthenticator;
import com.mycloud.security.repository.InMemoryRevokedTokenRepository;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

/**
 * Factory responsible for wiring all DataPlane components together.
 *
 * <p>Instantiation order:
 * <ol>
 *   <li>Repositories (InMemory implementations)</li>
 *   <li>Core services (AuthenticationService, TokenValidator, PDP, PEP, RateLimiter, etc.)</li>
 *   <li>Gateway filters (AuthFilter → AuthzFilter → RateLimitFilter → RoutingFilter)</li>
 *   <li>APIGateway with assembled FilterChain</li>
 *   <li>DataPlane singleton initialization</li>
 * </ol>
 *
 * <p>Requirements: 8.1, 8.8, 12.10, 14.6, 14.8, 14.9, NF-1, NF-3, NF-4, NF-5
 */
public final class DataPlaneFactory {

    /** Default HMAC-SHA256 signing key — override in production via configuration. */
    private static final byte[] DEFAULT_SIGNING_KEY =
            "mycloud-default-signing-key-32bytes!!".getBytes(StandardCharsets.UTF_8);

    /** Default service name used by the RateLimitFilter when path resolution fails. */
    private static final String DEFAULT_SERVICE_NAME = "gateway";

    /** Default DataPlane service identifier for inter-service auth. */
    private static final String DATAPLANE_SERVICE_ID = "dataplane";

    /** Default client credentials for the DataPlane's inter-service authenticator. */
    private static final String DATAPLANE_CLIENT_ID = "dataplane-client";
    private static final String DATAPLANE_CLIENT_SECRET = "dataplane-secret";

    private DataPlaneFactory() {
        // utility class — no instances
    }

    /**
     * Creates and initializes the {@link DataPlane} singleton and returns a
     * {@link DataPlaneContext} that also exposes the repository instances needed
     * by the web-layer handlers.
     *
     * <p>If the singleton is already initialized this method still returns a fresh
     * context wrapping the existing singleton (repositories will be new empty instances
     * in that case — prefer calling this method only once at startup).
     *
     * @return a {@link DataPlaneContext} with the DataPlane and all repositories
     */
    public static DataPlaneContext createContext() {
        // ── 1. Repositories ──────────────────────────────────────────────────
        InMemoryRevokedTokenRepository revokedTokenRepo = new InMemoryRevokedTokenRepository();
        InMemoryUserRepository userRepo = new InMemoryUserRepository();
        InMemoryServicePrincipalRepository servicePrincipalRepo = new InMemoryServicePrincipalRepository();
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        InMemoryServiceInstanceRepository serviceInstanceRepo = new InMemoryServiceInstanceRepository();
        InMemoryRateLimitStateRepository rateLimitStateRepo = new InMemoryRateLimitStateRepository();
        InMemoryLockRepository lockRepo = new InMemoryLockRepository();
        InMemoryMetricsRepository metricsRepo = new InMemoryMetricsRepository();
        InMemoryRouteConfigRepository routeConfigRepo = new InMemoryRouteConfigRepository();

        // ── 2. Observability ─────────────────────────────────────────────────
        MetricsCollector metricsCollector = new MetricsCollector(metricsRepo);
        SLOEvaluator sloEvaluator = new SLOEvaluator(metricsCollector);

        // ── 3. Service Discovery ─────────────────────────────────────────────
        ServiceRegistry serviceRegistry = new ServiceRegistry(serviceInstanceRepo, 30_000L);

        // ── 4. Distributed Lock ──────────────────────────────────────────────
        LockManager lockManager = new LockManager(lockRepo);

        // ── 5. Authentication ────────────────────────────────────────────────
        TokenBlacklist tokenBlacklist = new TokenBlacklist(revokedTokenRepo);
        AuthenticationService authService = new AuthenticationService(
                DEFAULT_SIGNING_KEY, tokenBlacklist, userRepo, servicePrincipalRepo);
        TokenValidator tokenValidator = new TokenValidator(DEFAULT_SIGNING_KEY, tokenBlacklist);

        // ── 6. Inter-service Auth ────────────────────────────────────────────
        CertificateManager certManager = CertificateManager.createDefault();
        InterServiceAuthenticator interServiceAuthenticator = new InterServiceAuthenticator(
                certManager, authService, tokenValidator,
                DATAPLANE_SERVICE_ID, DATAPLANE_CLIENT_ID, DATAPLANE_CLIENT_SECRET);

        // ── 7. IAM ───────────────────────────────────────────────────────────
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(policyRepo);
        PolicyEnforcementPoint pep = new PolicyEnforcementPoint(pdp);

        // ── 8. Rate Limiting ─────────────────────────────────────────────────
        TokenBucketStrategy tokenBucketStrategy = new TokenBucketStrategy(1000, 100.0);
        Map<String, TierConfig> tierConfigs = Map.of(
                "free",     new TierConfig(100,  50,  20,  10),
                "standard", new TierConfig(500,  200, 100, 50),
                "premium",  new TierConfig(2000, 1000, 500, 200)
        );
        RateLimiter rateLimiter = new RateLimiter(tokenBucketStrategy, rateLimitStateRepo, tierConfigs);

        // ── 9. Load Balancer ─────────────────────────────────────────────────
        LoadBalancer loadBalancer = new LoadBalancer(serviceRegistry, new RoundRobinStrategy());

        // ── 10. Gateway Filters ──────────────────────────────────────────────
        AuthenticationFilter authFilter = new AuthenticationFilter(tokenValidator);
        AuthorizationFilter authzFilter = new AuthorizationFilter(pep);
        RateLimitFilter rateLimitFilter = new RateLimitFilter(rateLimiter, DEFAULT_SERVICE_NAME);
        RoutingFilter routingFilter = new RoutingFilter(loadBalancer);

        // ── 11. VPC Dev Seed (infra em memória para demo/dev) ─────────────────
        VpcDevSeedService vpcSeed = new VpcDevSeedService();
        VpcDevContext vpcCtx = vpcSeed.seed(
                serviceRegistry, metricsCollector, lockManager, routeConfigRepo);

        // ── 12. APIGateway principal (com auth) ───────────────────────────────
        RouteTable routeTable = new RouteTable(routeConfigRepo);
        APIGateway apiGateway = new APIGateway(
                List.of(authFilter, authzFilter, rateLimitFilter, routingFilter,
                        vpcCtx.enforcementFilter()),
                routeTable);

        // ── 12b. APIGateway VPC dev (sem auth — só Routing + VpcEnforcement) ──
        // Usado pelo handler HTTP em /app, /db etc. para testes via Postman sem token
        APIGateway vpcDevGateway = new APIGateway(
                List.of(routingFilter, vpcCtx.enforcementFilter()),
                routeTable);

        // ── 13. Initialize DataPlane singleton ───────────────────────────────
        DataPlane.initialize(
                serviceRegistry,
                lockManager,
                metricsCollector,
                authService,
                pdp,
                rateLimiter,
                loadBalancer,
                apiGateway,
                sloEvaluator,
                interServiceAuthenticator);

        return new DataPlaneContext(
                DataPlane.getInstance(),
                policyRepo,
                lockRepo,
                metricsRepo,
                routeConfigRepo,
                tierConfigs,
                vpcDevGateway,
                vpcCtx);
    }

    /**
     * Creates and initializes the {@link DataPlane} singleton with all components wired.
     *
     * <p>Calling this method when the singleton is already initialized is a no-op.
     *
     * @return the fully initialized {@link DataPlane} singleton
     */
    public static DataPlane createAndInitialize() {
        // ── 1. Repositories ──────────────────────────────────────────────────
        InMemoryRevokedTokenRepository revokedTokenRepo = new InMemoryRevokedTokenRepository();
        InMemoryUserRepository userRepo = new InMemoryUserRepository();
        InMemoryServicePrincipalRepository servicePrincipalRepo = new InMemoryServicePrincipalRepository();
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        InMemoryServiceInstanceRepository serviceInstanceRepo = new InMemoryServiceInstanceRepository();
        InMemoryRateLimitStateRepository rateLimitStateRepo = new InMemoryRateLimitStateRepository();
        InMemoryLockRepository lockRepo = new InMemoryLockRepository();
        InMemoryMetricsRepository metricsRepo = new InMemoryMetricsRepository();
        InMemoryRouteConfigRepository routeConfigRepo = new InMemoryRouteConfigRepository();

        // ── 2. Observability ─────────────────────────────────────────────────
        MetricsCollector metricsCollector = new MetricsCollector(metricsRepo);
        SLOEvaluator sloEvaluator = new SLOEvaluator(metricsCollector);

        // ── 3. Service Discovery ─────────────────────────────────────────────
        ServiceRegistry serviceRegistry = new ServiceRegistry(serviceInstanceRepo, 30_000L);

        // ── 4. Distributed Lock ──────────────────────────────────────────────
        LockManager lockManager = new LockManager(lockRepo);

        // ── 5. Authentication: TokenBlacklist → AuthenticationService → TokenValidator
        TokenBlacklist tokenBlacklist = new TokenBlacklist(revokedTokenRepo);
        AuthenticationService authService = new AuthenticationService(
                DEFAULT_SIGNING_KEY, tokenBlacklist, userRepo, servicePrincipalRepo);
        TokenValidator tokenValidator = new TokenValidator(DEFAULT_SIGNING_KEY, tokenBlacklist);

        // ── 6. Inter-service Auth: CertificateManager → InterServiceAuthenticator
        CertificateManager certManager = CertificateManager.createDefault();
        InterServiceAuthenticator interServiceAuthenticator = new InterServiceAuthenticator(
                certManager, authService, tokenValidator,
                DATAPLANE_SERVICE_ID, DATAPLANE_CLIENT_ID, DATAPLANE_CLIENT_SECRET);

        // ── 7. IAM: PDP → PEP ────────────────────────────────────────────────
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(policyRepo);
        PolicyEnforcementPoint pep = new PolicyEnforcementPoint(pdp);

        // ── 8. Rate Limiting ─────────────────────────────────────────────────
        TokenBucketStrategy tokenBucketStrategy = new TokenBucketStrategy(1000, 100.0);
        Map<String, TierConfig> tierConfigs = Map.of(
                "free",     new TierConfig(100,  50,  20,  10),
                "standard", new TierConfig(500,  200, 100, 50),
                "premium",  new TierConfig(2000, 1000, 500, 200)
        );
        RateLimiter rateLimiter = new RateLimiter(tokenBucketStrategy, rateLimitStateRepo, tierConfigs);

        // ── 9. Load Balancer ─────────────────────────────────────────────────
        LoadBalancer loadBalancer = new LoadBalancer(serviceRegistry, new RoundRobinStrategy());

        // ── 10. Gateway Filters (Chain of Responsibility) ────────────────────
        AuthenticationFilter authFilter = new AuthenticationFilter(tokenValidator);
        AuthorizationFilter authzFilter = new AuthorizationFilter(pep);
        RateLimitFilter rateLimitFilter = new RateLimitFilter(rateLimiter, DEFAULT_SERVICE_NAME);
        RoutingFilter routingFilter = new RoutingFilter(loadBalancer);

        // ── 11. APIGateway with FilterChain: Auth → Authz → RateLimit → Routing
        RouteTable routeTable = new RouteTable(routeConfigRepo);
        APIGateway apiGateway = new APIGateway(
                List.of(authFilter, authzFilter, rateLimitFilter, routingFilter),
                routeTable);

        // ── 12. Initialize DataPlane singleton ───────────────────────────────
        DataPlane.initialize(
                serviceRegistry,
                lockManager,
                metricsCollector,
                authService,
                pdp,
                rateLimiter,
                loadBalancer,
                apiGateway,
                sloEvaluator,
                interServiceAuthenticator);

        return DataPlane.getInstance();
    }
}

package com.mycloud.service;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.gateway.routing.APIGateway;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.SLOEvaluator;
import com.mycloud.ratelimit.RateLimiter;
import com.mycloud.security.auth.AuthenticationService;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.interservice.InterServiceAuthenticator;

/**
 * Central Data Plane singleton that aggregates all core infrastructure components.
 *
 * <p>Uses double-checked locking to guarantee a single instance across the JVM.
 * {@link #getInstance()} auto-initializes via {@link DataPlaneFactory} on first call
 * when {@link #initialize} has not been called explicitly.
 *
 * <p>A package-private {@link #resetInstance()} method is provided for testing.
 *
 * <p>Requirements: 14.7, 14.8, NF-1, NF-3, NF-4, NF-5
 */
public final class DataPlane {

    // ── Singleton ─────────────────────────────────────────────────────────────

    private static volatile DataPlane instance;

    /**
     * Returns the singleton {@link DataPlane} instance.
     *
     * <p>If {@link #initialize} has not been called yet, auto-initializes using
     * {@link DataPlaneFactory#createAndInitialize()} with default in-memory components.
     *
     * @return the fully initialized singleton
     */
    public static DataPlane getInstance() {
        if (instance == null) {
            synchronized (DataPlane.class) {
                if (instance == null) {
                    DataPlaneFactory.createAndInitialize();
                }
            }
        }
        return instance;
    }

    /**
     * Initializes the singleton with all required components.
     * Must be called exactly once at application startup before {@link #getInstance()}.
     *
     * <p>Subsequent calls are ignored if the instance is already initialized.
     *
     * @param serviceRegistry        registry for service discovery
     * @param lockManager            distributed lock manager
     * @param metricsCollector       Four Golden Signals collector
     * @param authService            authentication service (SSO / JWT)
     * @param pdp                    policy decision point (IAM)
     * @param rateLimiter            multi-level rate limiter
     * @param loadBalancer           load balancer with circuit breaker
     * @param apiGateway             API gateway (filter chain entry point)
     */
    public static void initialize(ServiceRegistry serviceRegistry,
                                   LockManager lockManager,
                                   MetricsCollector metricsCollector,
                                   AuthenticationService authService,
                                   PolicyDecisionPoint pdp,
                                   RateLimiter rateLimiter,
                                   LoadBalancer loadBalancer,
                                   APIGateway apiGateway) {
        if (instance == null) {
            synchronized (DataPlane.class) {
                if (instance == null) {
                    instance = new DataPlane(
                            serviceRegistry, lockManager, metricsCollector,
                            authService, pdp, rateLimiter, loadBalancer, apiGateway,
                            null, null);
                }
            }
        }
    }

    /**
     * Initializes the singleton with all components including SLOEvaluator and
     * InterServiceAuthenticator.
     *
     * <p>Subsequent calls are ignored if the instance is already initialized.
     *
     * @param serviceRegistry        registry for service discovery
     * @param lockManager            distributed lock manager
     * @param metricsCollector       Four Golden Signals collector
     * @param authService            authentication service (SSO / JWT)
     * @param pdp                    policy decision point (IAM)
     * @param rateLimiter            multi-level rate limiter
     * @param loadBalancer           load balancer with circuit breaker
     * @param apiGateway             API gateway (filter chain entry point)
     * @param sloEvaluator           SLO evaluator connected to MetricsCollector
     * @param interServiceAuth       inter-service authenticator for Zero Trust
     */
    public static void initialize(ServiceRegistry serviceRegistry,
                                   LockManager lockManager,
                                   MetricsCollector metricsCollector,
                                   AuthenticationService authService,
                                   PolicyDecisionPoint pdp,
                                   RateLimiter rateLimiter,
                                   LoadBalancer loadBalancer,
                                   APIGateway apiGateway,
                                   SLOEvaluator sloEvaluator,
                                   InterServiceAuthenticator interServiceAuth) {
        if (instance == null) {
            synchronized (DataPlane.class) {
                if (instance == null) {
                    instance = new DataPlane(
                            serviceRegistry, lockManager, metricsCollector,
                            authService, pdp, rateLimiter, loadBalancer, apiGateway,
                            sloEvaluator, interServiceAuth);
                }
            }
        }
    }

    /**
     * Resets the singleton — for testing only.
     */
    static void resetInstance() {
        synchronized (DataPlane.class) {
            instance = null;
        }
    }

    // ── State ─────────────────────────────────────────────────────────────────

    private final ServiceRegistry serviceRegistry;
    private final LockManager lockManager;
    private final MetricsCollector metricsCollector;
    private final AuthenticationService authService;
    private final PolicyDecisionPoint pdp;
    private final RateLimiter rateLimiter;
    private final LoadBalancer loadBalancer;
    private final APIGateway apiGateway;
    private final SLOEvaluator sloEvaluator;
    private final InterServiceAuthenticator interServiceAuth;

    // ── Constructor ───────────────────────────────────────────────────────────

    private DataPlane(ServiceRegistry serviceRegistry,
                      LockManager lockManager,
                      MetricsCollector metricsCollector,
                      AuthenticationService authService,
                      PolicyDecisionPoint pdp,
                      RateLimiter rateLimiter,
                      LoadBalancer loadBalancer,
                      APIGateway apiGateway,
                      SLOEvaluator sloEvaluator,
                      InterServiceAuthenticator interServiceAuth) {
        this.serviceRegistry = serviceRegistry;
        this.lockManager = lockManager;
        this.metricsCollector = metricsCollector;
        this.authService = authService;
        this.pdp = pdp;
        this.rateLimiter = rateLimiter;
        this.loadBalancer = loadBalancer;
        this.apiGateway = apiGateway;
        this.sloEvaluator = sloEvaluator;
        this.interServiceAuth = interServiceAuth;
    }

    // ── Getters ───────────────────────────────────────────────────────────────

    public ServiceRegistry getServiceRegistry() {
        return serviceRegistry;
    }

    public LockManager getLockManager() {
        return lockManager;
    }

    public MetricsCollector getMetricsCollector() {
        return metricsCollector;
    }

    public AuthenticationService getAuthService() {
        return authService;
    }

    public PolicyDecisionPoint getPdp() {
        return pdp;
    }

    public RateLimiter getRateLimiter() {
        return rateLimiter;
    }

    public LoadBalancer getLoadBalancer() {
        return loadBalancer;
    }

    public APIGateway getApiGateway() {
        return apiGateway;
    }

    /**
     * Returns the {@link SLOEvaluator} connected to the {@link MetricsCollector}.
     * May be {@code null} if initialized via the legacy {@link #initialize} overload.
     */
    public SLOEvaluator getSloEvaluator() {
        return sloEvaluator;
    }

    /**
     * Returns the {@link InterServiceAuthenticator} for Zero Trust inter-service auth.
     * May be {@code null} if initialized via the legacy {@link #initialize} overload.
     */
    public InterServiceAuthenticator getInterServiceAuth() {
        return interServiceAuth;
    }
}

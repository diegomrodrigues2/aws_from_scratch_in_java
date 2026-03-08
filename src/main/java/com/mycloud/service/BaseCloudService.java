package com.mycloud.service;

import com.mycloud.core.resource.ResourceState;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.security.interservice.InterServiceAuthenticator;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Abstract base class for all cloud services (Template Method Pattern).
 *
 * <p>Defines the skeleton of the service lifecycle:
 * <ol>
 *   <li>{@link #start()} — PROVISIONING → onInitialize() → register → onStart() → ACTIVE → heartbeat + metrics</li>
 *   <li>{@link #stop()} — stop heartbeat → onStop() → deregister</li>
 * </ol>
 *
 * <p>Subclasses implement the abstract hooks {@link #onInitialize()}, {@link #onStart()},
 * and {@link #onStop()}. The optional {@link #onHealthCheck()} hook may be overridden to
 * provide custom health logic; the default implementation does nothing (returns HEALTHY).
 *
 * <p>Requirements: 15.1, 15.2, 15.3, 15.4, 15.5, 15.6, 15.7, 12.10, 14.9
 */
public abstract class BaseCloudService {

    private static final Logger LOGGER = Logger.getLogger(BaseCloudService.class.getName());

    /** Default heartbeat interval in seconds. */
    private static final long DEFAULT_HEARTBEAT_INTERVAL_SECONDS = 10L;

    private final String serviceId;
    private final String instanceId;
    private final String host;
    private final int port;
    private final String version;
    private final ServiceRegistry serviceRegistry;
    private final MetricsCollector metricsCollector;
    private final InterServiceAuthenticator authenticator;
    private final ScheduledExecutorService scheduler;
    private volatile ResourceState state;

    // ── Constructor ───────────────────────────────────────────────────────────

    /**
     * Creates a new service instance.
     *
     * @param serviceId       logical service identifier
     * @param host            host/IP this instance is bound to
     * @param port            port this instance listens on
     * @param version         service version string
     * @param serviceRegistry registry for auto-registration and heartbeat
     * @param metricsCollector collector for Four Golden Signals
     * @param authenticator   inter-service authenticator
     */
    protected BaseCloudService(String serviceId,
                                String host,
                                int port,
                                String version,
                                ServiceRegistry serviceRegistry,
                                MetricsCollector metricsCollector,
                                InterServiceAuthenticator authenticator) {
        this.serviceId = serviceId;
        this.instanceId = UUID.randomUUID().toString();
        this.host = host;
        this.port = port;
        this.version = version;
        this.serviceRegistry = serviceRegistry;
        this.metricsCollector = metricsCollector;
        this.authenticator = authenticator;
        this.scheduler = Executors.newSingleThreadScheduledExecutor();
        this.state = ResourceState.PROVISIONING;
    }

    // ── Template Method: Lifecycle ────────────────────────────────────────────

    /**
     * Starts the service following the Template Method lifecycle.
     *
     * <p>Flow: PROVISIONING → onInitialize() → register → onStart() → ACTIVE → heartbeat + metrics.
     * If {@link #onInitialize()} throws, the state is set to FAILED and the error is logged.
     */
    public final void start() {
        try {
            state = ResourceState.PROVISIONING;
            onInitialize();
            serviceRegistry.register(buildServiceInstance());
            onStart();
            state = ResourceState.ACTIVE;
            startHeartbeat();
            startMetricsCollection();
        } catch (Exception e) {
            state = ResourceState.FAILED;
            LOGGER.log(Level.SEVERE, "Service initialization failed for " + serviceId + ": " + e.getMessage(), e);
        }
    }

    /**
     * Stops the service: stops heartbeat, calls {@link #onStop()}, then deregisters.
     */
    public final void stop() {
        stopHeartbeat();
        onStop();
        serviceRegistry.deregister(serviceId, instanceId);
    }

    // ── Health Check ──────────────────────────────────────────────────────────

    /**
     * Performs a health check by delegating to {@link #onHealthCheck()}.
     *
     * @return {@link HealthStatus#HEALTHY} if {@code onHealthCheck()} completes normally,
     *         {@link HealthStatus#UNHEALTHY} if it throws any exception
     */
    public final HealthStatus healthCheck() {
        try {
            onHealthCheck();
            return HealthStatus.HEALTHY;
        } catch (Exception e) {
            return HealthStatus.UNHEALTHY;
        }
    }

    // ── Abstract Hooks ────────────────────────────────────────────────────────

    /**
     * Called during {@link #start()} before registration.
     * Subclasses perform initialization here (e.g. open connections, load config).
     *
     * @throws Exception if initialization fails; causes state to transition to FAILED
     */
    protected abstract void onInitialize() throws Exception;

    /**
     * Called during {@link #start()} after registration, just before the service goes ACTIVE.
     * Subclasses start background work here.
     */
    protected abstract void onStart();

    /**
     * Called during {@link #stop()} before deregistration.
     * Subclasses release resources here.
     */
    protected abstract void onStop();

    /**
     * Optional health check hook. Default implementation does nothing (returns HEALTHY).
     * Subclasses may throw any exception to signal UNHEALTHY.
     */
    protected void onHealthCheck() {
        // default: healthy — subclasses may override to perform custom checks
    }

    // ── Accessors ─────────────────────────────────────────────────────────────

    /** Returns the current lifecycle state of this service. */
    public ResourceState getState() {
        return state;
    }

    /** Returns the logical service identifier. */
    public String getServiceId() {
        return serviceId;
    }

    /** Returns the unique instance identifier (UUID). */
    public String getInstanceId() {
        return instanceId;
    }

    /** Returns the {@link MetricsCollector} for use by subclasses. */
    protected MetricsCollector getMetricsCollector() {
        return metricsCollector;
    }

    /** Returns the {@link InterServiceAuthenticator} for use by subclasses. */
    protected InterServiceAuthenticator getAuthenticator() {
        return authenticator;
    }

    // ── Private Helpers ───────────────────────────────────────────────────────

    private ServiceInstance buildServiceInstance() {
        return new ServiceInstance(
                serviceId,
                instanceId,
                host,
                port,
                version,
                "/healthz",
                Map.of(),
                HealthStatus.HEALTHY);
    }

    private void startHeartbeat() {
        scheduler.scheduleAtFixedRate(
                () -> {
                    try {
                        serviceRegistry.heartbeat(serviceId, instanceId);
                    } catch (Exception e) {
                        LOGGER.log(Level.WARNING, "Heartbeat failed for " + serviceId + "/" + instanceId, e);
                    }
                },
                DEFAULT_HEARTBEAT_INTERVAL_SECONDS,
                DEFAULT_HEARTBEAT_INTERVAL_SECONDS,
                TimeUnit.SECONDS);
    }

    private void stopHeartbeat() {
        scheduler.shutdownNow();
    }

    private void startMetricsCollection() {
        metricsCollector.recordRequest(serviceId);
    }
}

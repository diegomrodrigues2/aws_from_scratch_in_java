package com.mycloud.discovery;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Active health checker that periodically probes registered service instances
 * via HTTP GET to their {@code /healthz} endpoint (Runnable, Observer Pattern).
 *
 * <p>After {@code failureThreshold} consecutive probe failures for an instance,
 * the instance is deregistered from the {@link ServiceRegistry}.
 *
 * <p>Requirements: 5.9, 5.10
 */
public class HealthChecker implements Runnable {

    private static final Logger LOG = Logger.getLogger(HealthChecker.class.getName());

    private static final int DEFAULT_CONNECT_TIMEOUT_MS = 2_000;
    private static final int DEFAULT_READ_TIMEOUT_MS    = 2_000;

    private final ServiceRegistry registry;
    private final int probeIntervalMs;
    private final int failureThreshold;
    private final int connectTimeoutMs;
    private final int readTimeoutMs;

    /** instanceId → consecutive failure count */
    private final ConcurrentHashMap<String, Integer> consecutiveFailures = new ConcurrentHashMap<>();

    // ── Constructors ──────────────────────────────────────────────────────────

    /**
     * Creates a HealthChecker with custom HTTP timeouts.
     *
     * @param registry         the registry to query for instances and to deregister unhealthy ones
     * @param probeIntervalMs  milliseconds between probe rounds (used by the caller / scheduler)
     * @param failureThreshold number of consecutive failures before deregistering an instance
     * @param connectTimeoutMs HTTP connection timeout per probe
     * @param readTimeoutMs    HTTP read timeout per probe
     */
    public HealthChecker(ServiceRegistry registry,
                         int probeIntervalMs,
                         int failureThreshold,
                         int connectTimeoutMs,
                         int readTimeoutMs) {
        this.registry          = Objects.requireNonNull(registry, "registry must not be null");
        if (probeIntervalMs <= 0)  throw new IllegalArgumentException("probeIntervalMs must be positive");
        if (failureThreshold <= 0) throw new IllegalArgumentException("failureThreshold must be positive");
        if (connectTimeoutMs <= 0) throw new IllegalArgumentException("connectTimeoutMs must be positive");
        if (readTimeoutMs <= 0)    throw new IllegalArgumentException("readTimeoutMs must be positive");
        this.probeIntervalMs  = probeIntervalMs;
        this.failureThreshold = failureThreshold;
        this.connectTimeoutMs = connectTimeoutMs;
        this.readTimeoutMs    = readTimeoutMs;
    }

    /**
     * Creates a HealthChecker with default HTTP timeouts (2 s connect / 2 s read).
     *
     * @param registry         the registry to query and update
     * @param probeIntervalMs  milliseconds between probe rounds
     * @param failureThreshold consecutive failures before deregistering
     */
    public HealthChecker(ServiceRegistry registry, int probeIntervalMs, int failureThreshold) {
        this(registry, probeIntervalMs, failureThreshold,
             DEFAULT_CONNECT_TIMEOUT_MS, DEFAULT_READ_TIMEOUT_MS);
    }

    // ── Runnable ──────────────────────────────────────────────────────────────

    /**
     * Executes one probe round: probes every registered instance and deregisters
     * those that have exceeded the consecutive-failure threshold.
     *
     * <p>Intended to be submitted to a {@link java.util.concurrent.ScheduledExecutorService}
     * with a fixed delay equal to {@code probeIntervalMs}.
     */
    @Override
    public void run() {
        List<ServiceInstance> instances = registry.findAll();
        for (ServiceInstance instance : instances) {
            probeAndEvaluate(instance);
        }
    }

    // ── Probing ───────────────────────────────────────────────────────────────

    /**
     * Performs a single active HTTP GET probe against the instance's health endpoint.
     *
     * @param instance the instance to probe
     * @return {@link HealthStatus#HEALTHY} if the endpoint responds with HTTP 2xx,
     *         {@link HealthStatus#UNHEALTHY} otherwise
     */
    public HealthStatus probe(ServiceInstance instance) {
        Objects.requireNonNull(instance, "instance must not be null");
        String urlString = buildHealthUrl(instance);
        try {
            URI uri = URI.create(urlString);
            HttpURLConnection connection = (HttpURLConnection) uri.toURL().openConnection();
            connection.setRequestMethod("GET");
            connection.setConnectTimeout(connectTimeoutMs);
            connection.setReadTimeout(readTimeoutMs);
            connection.setInstanceFollowRedirects(false);
            int responseCode = connection.getResponseCode();
            connection.disconnect();
            return (responseCode >= 200 && responseCode < 300)
                    ? HealthStatus.HEALTHY
                    : HealthStatus.UNHEALTHY;
        } catch (IOException e) {
            LOG.log(Level.FINE, "Health probe failed for {0}: {1}",
                    new Object[]{urlString, e.getMessage()});
            return HealthStatus.UNHEALTHY;
        }
    }

    // ── Accessors ─────────────────────────────────────────────────────────────

    /** Returns the configured probe interval in milliseconds. */
    public int getProbeIntervalMs() {
        return probeIntervalMs;
    }

    /** Returns the configured consecutive-failure threshold. */
    public int getFailureThreshold() {
        return failureThreshold;
    }

    /**
     * Returns the current consecutive failure count for the given instance.
     * Returns 0 if no failures have been recorded.
     */
    public int getConsecutiveFailures(String instanceId) {
        return consecutiveFailures.getOrDefault(instanceId, 0);
    }

    // ── Internal ──────────────────────────────────────────────────────────────

    private void probeAndEvaluate(ServiceInstance instance) {
        HealthStatus result = probe(instance);
        String instanceId = instance.instanceId();

        if (result == HealthStatus.HEALTHY) {
            consecutiveFailures.remove(instanceId);
        } else {
            int failures = consecutiveFailures.merge(instanceId, 1, Integer::sum);
            LOG.log(Level.FINE, "Instance {0} failed probe ({1}/{2})",
                    new Object[]{instanceId, failures, failureThreshold});

            if (failures >= failureThreshold) {
                LOG.log(Level.INFO,
                        "Instance {0} exceeded failure threshold ({1}); deregistering.",
                        new Object[]{instanceId, failureThreshold});
                consecutiveFailures.remove(instanceId);
                registry.deregister(instance.serviceId(), instanceId);
            }
        }
    }

    private static String buildHealthUrl(ServiceInstance instance) {
        String endpoint = instance.healthEndpoint();
        // If the healthEndpoint is already a full URL, use it directly.
        if (endpoint.startsWith("http://") || endpoint.startsWith("https://")) {
            return endpoint;
        }
        // Otherwise build from host + port + endpoint path.
        String path = endpoint.startsWith("/") ? endpoint : "/" + endpoint;
        return "http://" + instance.host() + ":" + instance.port() + path;
    }
}

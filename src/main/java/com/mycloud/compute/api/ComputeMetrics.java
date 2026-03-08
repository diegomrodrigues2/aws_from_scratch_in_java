package com.mycloud.compute.api;

import com.mycloud.observability.MetricsCollector;

import java.util.Objects;

/**
 * Facade for recording Four Golden Signals metrics for the compute API.
 * Wraps a {@link MetricsCollector} and provides compute-specific recording methods.
 *
 * Requirements: 14.4
 */
public final class ComputeMetrics {

    static final String SERVICE_NAME = "compute-api";

    private final MetricsCollector metricsCollector;

    public ComputeMetrics(MetricsCollector metricsCollector) {
        this.metricsCollector = Objects.requireNonNull(metricsCollector, "metricsCollector must not be null");
    }

    /** Records a single API call (traffic signal). */
    public void recordApiCall(String operation) {
        metricsCollector.recordRequest(SERVICE_NAME);
    }

    /** Computes elapsed time from startTimeMs and records latency. */
    public void recordApiLatency(String operation, long startTimeMs) {
        long elapsedMs = System.currentTimeMillis() - startTimeMs;
        metricsCollector.recordLatency(SERVICE_NAME, elapsedMs);
    }

    /** Records an API error with the given HTTP status code. */
    public void recordApiError(String operation, int statusCode) {
        metricsCollector.recordError(SERVICE_NAME, statusCode);
    }

    /** Records instance saturation as running/max ratio. */
    public void recordInstanceSaturation(int runningInstances, int maxInstances) {
        double saturation = maxInstances > 0 ? (double) runningInstances / maxInstances : 0.0;
        metricsCollector.recordSaturation(SERVICE_NAME, saturation);
    }
}

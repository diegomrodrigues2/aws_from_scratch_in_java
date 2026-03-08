package com.mycloud.observability;

import com.mycloud.observability.repository.MetricsRepository;

import java.util.Collections;
import java.util.Map;

/**
 * Collects the Four Golden Signals (latency, traffic, errors, saturation) per service
 * and exposes them as a plain-text key-value endpoint compatible with /metrics.
 *
 * <p>Storage is delegated to a {@link MetricsRepository} so the backing store can be
 * swapped without changing this class (e.g. in-memory → distributed cache).
 */
public class MetricsCollector {

    /** Default observation window used when exposing metrics (last 60 seconds). */
    private static final long DEFAULT_WINDOW_MS = 60_000L;

    /** Percentiles exposed in the /metrics output. */
    private static final double P50 = 0.50;
    private static final double P95 = 0.95;
    private static final double P99 = 0.99;

    private final MetricsRepository repository;

    public MetricsCollector(MetricsRepository repository) {
        this.repository = repository;
    }

    // --- recording methods ---

    /** Records a latency observation (in milliseconds) for the given service. */
    public void recordLatency(String service, double ms) {
        goldenSignalsFor(service).getLatency().record(ms, Collections.emptyMap());
    }

    /** Records a single request event for the given service (used to compute traffic rate). */
    public void recordRequest(String service) {
        goldenSignalsFor(service).getTraffic().record(1.0, Collections.emptyMap());
    }

    /** Records an error event for the given service with the HTTP status code as a label. */
    public void recordError(String service, int statusCode) {
        Map<String, String> labels = Map.of("status", String.valueOf(statusCode));
        goldenSignalsFor(service).getErrors().record(1.0, labels);
    }

    /** Records a resource utilization value (0.0–1.0) for the given service. */
    public void recordSaturation(String service, double utilization) {
        goldenSignalsFor(service).getSaturation().record(utilization, Collections.emptyMap());
    }

    // --- exposition ---

    /**
     * Returns all collected metrics in a plain-text key=value format suitable for
     * the /metrics HTTP endpoint.
     *
     * <p>Example output:
     * <pre>
     * my-service.latency.p50=5.0
     * my-service.latency.p95=12.5
     * my-service.latency.p99=20.0
     * my-service.traffic.rate=100.0
     * my-service.errors.rate=2.5
     * my-service.saturation.p99=0.85
     * </pre>
     */
    public String exposeMetrics() {
        StringBuilder sb = new StringBuilder();
        for (String service : repository.findAllServiceNames()) {
            GoldenSignals signals = repository.findByService(service).orElseThrow();
            appendLatencyMetrics(sb, service, signals);
            appendTrafficMetrics(sb, service, signals);
            appendErrorMetrics(sb, service, signals);
            appendSaturationMetrics(sb, service, signals);
        }
        return sb.toString();
    }

    // --- golden signals access ---

    /**
     * Returns the {@link GoldenSignals} for the given service, or empty if no metrics
     * have been recorded yet.
     *
     * <p>Used by {@link SLOEvaluator} to read raw time-series data without coupling it
     * to the repository layer directly.
     */
    public java.util.Optional<GoldenSignals> getGoldenSignals(String service) {
        return repository.findByService(service);
    }

    // --- private helpers ---

    /** Returns existing GoldenSignals for the service, creating and persisting them if absent. */
    private GoldenSignals goldenSignalsFor(String service) {
        return repository.findByService(service).orElseGet(() -> {
            GoldenSignals signals = new GoldenSignals(service);
            repository.save(service, signals);
            return signals;
        });
    }

    private void appendLatencyMetrics(StringBuilder sb, String service, GoldenSignals signals) {
        TimeSeries latency = signals.getLatency();
        sb.append(service).append(".latency.p50=")
          .append(latency.percentile(P50, DEFAULT_WINDOW_MS)).append('\n');
        sb.append(service).append(".latency.p95=")
          .append(latency.percentile(P95, DEFAULT_WINDOW_MS)).append('\n');
        sb.append(service).append(".latency.p99=")
          .append(latency.percentile(P99, DEFAULT_WINDOW_MS)).append('\n');
    }

    private void appendTrafficMetrics(StringBuilder sb, String service, GoldenSignals signals) {
        double trafficRate = signals.getTraffic().rate(DEFAULT_WINDOW_MS);
        sb.append(service).append(".traffic.rate=").append(trafficRate).append('\n');
    }

    private void appendErrorMetrics(StringBuilder sb, String service, GoldenSignals signals) {
        double errorRate = signals.getErrors().rate(DEFAULT_WINDOW_MS);
        sb.append(service).append(".errors.rate=").append(errorRate).append('\n');
    }

    private void appendSaturationMetrics(StringBuilder sb, String service, GoldenSignals signals) {
        double satP99 = signals.getSaturation().percentile(P99, DEFAULT_WINDOW_MS);
        sb.append(service).append(".saturation.p99=").append(satP99).append('\n');
    }
}

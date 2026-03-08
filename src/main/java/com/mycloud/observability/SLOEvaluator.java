package com.mycloud.observability;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Evaluates Service Level Objectives and manages error budgets (Observer Pattern).
 *
 * <p>Compliance is computed from the raw {@link GoldenSignals} stored in the
 * {@link MetricsCollector}. When an error budget reaches zero, all registered
 * {@link AlertObserver}s are notified.
 *
 * <h3>Metric naming convention</h3>
 * <ul>
 *   <li>{@code latency.p95} / {@code latency.p99} / {@code latency.p50} — percentile latency</li>
 *   <li>{@code errors.rate} — error rate (events/s)</li>
 *   <li>{@code traffic.rate} — request rate (events/s)</li>
 *   <li>{@code saturation.p99} — saturation percentile</li>
 * </ul>
 *
 * <h3>Compliance semantics</h3>
 * <ul>
 *   <li>Latency SLOs: compliance = fraction of requests within the target latency.
 *       Approximated as {@code 1.0} when the measured percentile is within target,
 *       {@code 0.0} otherwise.</li>
 *   <li>Rate-based SLOs (errors, traffic, saturation): compliance = {@code 1.0} when
 *       the measured value is ≤ target, {@code 0.0} otherwise.</li>
 * </ul>
 */
public class SLOEvaluator {

    private final MetricsCollector metrics;
    private final List<AlertObserver> alertObservers;

    public SLOEvaluator(MetricsCollector metrics) {
        this.metrics = metrics;
        this.alertObservers = new CopyOnWriteArrayList<>();
    }

    // --- observer management ---

    /** Registers an observer to be notified when an error budget is exhausted. */
    public void addObserver(AlertObserver observer) {
        alertObservers.add(observer);
    }

    /** Removes a previously registered observer. */
    public void removeObserver(AlertObserver observer) {
        alertObservers.remove(observer);
    }

    // --- SLO evaluation ---

    /**
     * Evaluates the compliance ratio for the given service and SLO configuration.
     *
     * @param service the service name
     * @param config  the SLO configuration
     * @return compliance ratio in [0.0, 1.0]; 1.0 = fully compliant, 0.0 = fully violated
     */
    public double evaluateSLO(String service, SLOConfig config) {
        Optional<GoldenSignals> signals = metrics.getGoldenSignals(service);
        if (signals.isEmpty()) {
            return 1.0; // no data → assume compliant
        }
        return computeCompliance(signals.get(), config);
    }

    /**
     * Returns the remaining error budget for the given service and SLO configuration.
     *
     * <p>Formula: {@code remaining = max(0, errorBudget - (1.0 - compliance))}
     * where {@code errorBudget = 1.0 - sloTarget}.
     *
     * <p>When the remaining budget reaches {@code 0.0}, all registered observers are
     * notified via {@link AlertObserver#onAlert(Alert)}.
     *
     * @param service the service name
     * @param config  the SLO configuration
     * @return remaining error budget in [0.0, 1.0]
     */
    public double getErrorBudgetRemaining(String service, SLOConfig config) {
        double compliance = evaluateSLO(service, config);
        double errorBudget = 1.0 - config.target();
        double violationRate = 1.0 - compliance;
        double remaining = Math.max(0.0, errorBudget - violationRate);

        if (remaining == 0.0) {
            fireAlert(service, config, compliance);
        }

        return remaining;
    }

    // --- private helpers ---

    private double computeCompliance(GoldenSignals signals, SLOConfig config) {
        String metric = config.metric();
        double target = config.target();
        long windowMs = config.windowMs();

        if (metric.startsWith("latency.")) {
            return computeLatencyCompliance(signals.getLatency(), metric, target, windowMs);
        }
        if (metric.startsWith("errors.")) {
            return computeRateCompliance(signals.getErrors(), target, windowMs);
        }
        if (metric.startsWith("traffic.")) {
            return computeRateCompliance(signals.getTraffic(), target, windowMs);
        }
        if (metric.startsWith("saturation.")) {
            return computePercentileCompliance(signals.getSaturation(), metric, target, windowMs);
        }
        // Unknown metric type — assume compliant
        return 1.0;
    }

    /**
     * Latency compliance: 1.0 if the requested percentile is within target, 0.0 otherwise.
     * This is a binary approximation: the percentile either meets the SLO or it doesn't.
     */
    private double computeLatencyCompliance(TimeSeries latency, String metric,
                                             double targetMs, long windowMs) {
        double percentileValue = measurePercentile(latency, metric, windowMs);
        return percentileValue <= targetMs ? 1.0 : 0.0;
    }

    /**
     * Rate-based compliance: 1.0 if the current rate is ≤ target, 0.0 otherwise.
     */
    private double computeRateCompliance(TimeSeries series, double targetRate, long windowMs) {
        double currentRate = series.rate(windowMs);
        return currentRate <= targetRate ? 1.0 : 0.0;
    }

    /**
     * Percentile-based compliance (e.g. saturation.p99): 1.0 if ≤ target, 0.0 otherwise.
     */
    private double computePercentileCompliance(TimeSeries series, String metric,
                                                double target, long windowMs) {
        double value = measurePercentile(series, metric, windowMs);
        return value <= target ? 1.0 : 0.0;
    }

    /** Extracts the percentile level from the metric name suffix (e.g. "latency.p95" → 0.95). */
    private double measurePercentile(TimeSeries series, String metric, long windowMs) {
        double p = parsePercentileFromMetric(metric);
        return series.percentile(p, windowMs);
    }

    /**
     * Parses the percentile fraction from a metric name like {@code latency.p95}.
     * Defaults to p99 (0.99) for unrecognised suffixes.
     */
    private double parsePercentileFromMetric(String metric) {
        int dotIndex = metric.lastIndexOf('.');
        if (dotIndex < 0) {
            return 0.99;
        }
        String suffix = metric.substring(dotIndex + 1); // e.g. "p95"
        if (suffix.startsWith("p") || suffix.startsWith("P")) {
            try {
                int percentileInt = Integer.parseInt(suffix.substring(1));
                return percentileInt / 100.0;
            } catch (NumberFormatException ignored) {
                // fall through to default
            }
        }
        return 0.99;
    }

    private void fireAlert(String service, SLOConfig config, double compliance) {
        String message = String.format(
                "Error budget exhausted for SLO '%s' on service '%s'. " +
                "Compliance=%.4f, target=%.4f",
                config.metric(), service, compliance, config.target());

        Alert alert = new Alert(service, config.metric(), message, System.currentTimeMillis());
        for (AlertObserver observer : alertObservers) {
            observer.onAlert(alert);
        }
    }
}

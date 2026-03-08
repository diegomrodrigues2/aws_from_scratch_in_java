package com.mycloud.web.handlers;

import com.mycloud.observability.GoldenSignals;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.MetricsRepository;
import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.MetricsNotFoundException;
import com.mycloud.web.ValidationException;
import com.sun.net.httpserver.HttpExchange;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * HTTP handler for Observability / Metrics endpoints.
 *
 * <ul>
 *   <li>GET /api/metrics → list all services with recorded metrics</li>
 *   <li>GET /api/metrics/{serviceName} → Golden Signals for a specific service</li>
 * </ul>
 *
 * <p>Percentiles and rates are computed over a 60-second window.
 * Values are rounded to 3 decimal places.
 *
 * <p>Validates: Requirements 5.1, 5.2, 5.3, 5.5
 */
public final class MetricsHandler extends HandlerTemplate {

    private static final long WINDOW_MS = 60_000L;

    private final DataPlane dataPlane;
    private final MetricsRepository metricsRepository;

    public MetricsHandler(DataPlane dataPlane, MetricsRepository metricsRepository) {
        this.dataPlane = dataPlane;
        this.metricsRepository = metricsRepository;
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // No additional validation needed
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        // path[0]="api", path[1]="metrics", path[2]=serviceName (optional)
        String serviceName = params.get("path[2]");

        if (serviceName == null) {
            return listServices();
        }

        return getGoldenSignals(serviceName);
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Map<String, Object> listServices() {
        List<String> names = new ArrayList<>(metricsRepository.findAllServiceNames());
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Services", names);
        return result;
    }

    private Map<String, Object> getGoldenSignals(String serviceName) throws MetricsNotFoundException {
        MetricsCollector collector = dataPlane.getMetricsCollector();
        Optional<GoldenSignals> signals = collector.getGoldenSignals(serviceName);
        if (signals.isEmpty()) {
            throw new MetricsNotFoundException(serviceName);
        }

        GoldenSignals gs = signals.get();

        Map<String, Object> latency = new LinkedHashMap<>();
        latency.put("P50", round3(gs.getLatency().percentile(0.50, WINDOW_MS)));
        latency.put("P95", round3(gs.getLatency().percentile(0.95, WINDOW_MS)));
        latency.put("P99", round3(gs.getLatency().percentile(0.99, WINDOW_MS)));

        Map<String, Object> traffic = new LinkedHashMap<>();
        traffic.put("Rate", round3(gs.getTraffic().rate(WINDOW_MS)));

        Map<String, Object> errors = new LinkedHashMap<>();
        errors.put("Rate", round3(gs.getErrors().rate(WINDOW_MS)));

        Map<String, Object> saturation = new LinkedHashMap<>();
        saturation.put("P99", round3(gs.getSaturation().percentile(0.99, WINDOW_MS)));

        Map<String, Object> metrics = new LinkedHashMap<>();
        metrics.put("ServiceName", serviceName);
        metrics.put("Latency",     latency);
        metrics.put("Traffic",     traffic);
        metrics.put("Errors",      errors);
        metrics.put("Saturation",  saturation);
        metrics.put("Timestamp",   Instant.now().toString());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Metrics", metrics);
        return result;
    }

    private static double round3(double value) {
        return Math.round(value * 1000.0) / 1000.0;
    }
}

package com.mycloud.web.handlers;

import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.ValidationException;
import com.sun.net.httpserver.HttpExchange;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * HTTP handler for {@code GET /api/health}.
 *
 * <p>Checks whether each DataPlane component is non-null and returns:
 * <ul>
 *   <li>HTTP 200 with status {@code HEALTHY} when all components are initialized.</li>
 *   <li>HTTP 503 with status {@code DEGRADED} when any component is null.</li>
 * </ul>
 *
 * <p>Response includes {@code Timestamp} (ISO-8601), {@code Version} and a
 * {@code Components} map with {@code INITIALIZED} / {@code NOT_INITIALIZED} per component.
 *
 * <p>Validates: Requirements 10.1, 10.2, 10.3
 */
public final class HealthHandler extends HandlerTemplate {

    private static final String VERSION = "1.0.0";
    private static final String STATUS_HEALTHY  = "HEALTHY";
    private static final String STATUS_DEGRADED = "DEGRADED";
    private static final String INITIALIZED     = "INITIALIZED";
    private static final String NOT_INITIALIZED = "NOT_INITIALIZED";

    private final DataPlane dataPlane;

    public HealthHandler(DataPlane dataPlane) {
        this.dataPlane = dataPlane;
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // No parameters to validate for health check
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) {
        Map<String, String> components = buildComponentStatus();
        boolean allHealthy = !components.containsValue(NOT_INITIALIZED);

        String status = allHealthy ? STATUS_HEALTHY : STATUS_DEGRADED;
        if (!allHealthy) {
            responseStatusCode = 503;
        }

        Map<String, Object> healthCheck = new LinkedHashMap<>();
        healthCheck.put("Status", status);
        healthCheck.put("Timestamp", Instant.now().toString());
        healthCheck.put("Version", VERSION);
        healthCheck.put("Components", components);

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("HealthCheck", healthCheck);
        return result;
    }

    private Map<String, String> buildComponentStatus() {
        Map<String, String> components = new LinkedHashMap<>();
        components.put("ServiceRegistry",           componentStatus(dataPlane.getServiceRegistry()));
        components.put("LockManager",               componentStatus(dataPlane.getLockManager()));
        components.put("MetricsCollector",          componentStatus(dataPlane.getMetricsCollector()));
        components.put("AuthenticationService",     componentStatus(dataPlane.getAuthService()));
        components.put("PolicyDecisionPoint",       componentStatus(dataPlane.getPdp()));
        components.put("RateLimiter",               componentStatus(dataPlane.getRateLimiter()));
        components.put("LoadBalancer",              componentStatus(dataPlane.getLoadBalancer()));
        components.put("APIGateway",                componentStatus(dataPlane.getApiGateway()));
        components.put("SLOEvaluator",              componentStatus(dataPlane.getSloEvaluator()));
        components.put("InterServiceAuthenticator", componentStatus(dataPlane.getInterServiceAuth()));
        return components;
    }

    private static String componentStatus(Object component) {
        return component != null ? INITIALIZED : NOT_INITIALIZED;
    }
}

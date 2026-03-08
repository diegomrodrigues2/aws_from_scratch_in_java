package com.mycloud.web.handlers;

import com.mycloud.observability.SLOConfig;
import com.mycloud.observability.SLOEvaluator;
import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.ValidationException;
import com.sun.net.httpserver.HttpExchange;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HTTP handler for SLO endpoints.
 *
 * <ul>
 *   <li>GET /api/slos → list all SLOs with compliance and error budget</li>
 * </ul>
 *
 * <p>The list of SLO entries (service name + config) is provided at construction time,
 * since the {@link SLOEvaluator} does not maintain a persistent list of configs.
 *
 * <p>Validates: Requirements 5.4
 */
public final class SLOHandler extends HandlerTemplate {

    /** Associates a service name with its SLO configuration. */
    public record SLOEntry(String serviceName, SLOConfig config) {}

    private final DataPlane dataPlane;
    private final List<SLOEntry> sloEntries;

    public SLOHandler(DataPlane dataPlane, List<SLOEntry> sloEntries) {
        this.dataPlane  = dataPlane;
        this.sloEntries = List.copyOf(sloEntries);
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // No parameters to validate
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) {
        SLOEvaluator evaluator = dataPlane.getSloEvaluator();
        List<Map<String, Object>> sloList = new ArrayList<>();

        for (SLOEntry entry : sloEntries) {
            double compliance          = evaluator.evaluateSLO(entry.serviceName(), entry.config());
            double errorBudgetRemaining = evaluator.getErrorBudgetRemaining(entry.serviceName(), entry.config());

            Map<String, Object> sloMap = new LinkedHashMap<>();
            sloMap.put("Metric",               entry.config().metric());
            sloMap.put("Target",               entry.config().target());
            sloMap.put("WindowMs",             entry.config().windowMs());
            sloMap.put("Compliance",           compliance);
            sloMap.put("ErrorBudgetRemaining", errorBudgetRemaining);
            sloMap.put("ServiceName",          entry.serviceName());
            sloList.add(sloMap);
        }

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("SLOs", sloList);
        return result;
    }
}

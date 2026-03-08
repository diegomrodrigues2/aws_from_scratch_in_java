package com.mycloud.web.handlers;

import com.mycloud.gateway.repository.RouteConfigRepository;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.RouteNotFoundException;
import com.mycloud.web.ValidationException;
import com.sun.net.httpserver.HttpExchange;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * HTTP handler for API Gateway route endpoints.
 *
 * <ul>
 *   <li>GET /api/gateway/routes → all configured routes</li>
 *   <li>GET /api/gateway/routes/{path} → routes for a specific path</li>
 * </ul>
 *
 * <p>Validates: Requirements 9.1, 9.2, 9.3
 */
public final class GatewayHandler extends HandlerTemplate {

    private final DataPlane dataPlane;
    private final RouteConfigRepository routeConfigRepository;

    public GatewayHandler(DataPlane dataPlane, RouteConfigRepository routeConfigRepository) {
        this.dataPlane = dataPlane;
        this.routeConfigRepository = routeConfigRepository;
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
        // path[0]="api", path[1]="gateway", path[2]="routes", path[3]=routePath (optional)
        String routePath = params.get("path[3]"); // optional route path segment

        if (routePath != null) {
            return getRoutesForPath("/" + routePath);
        }

        return getAllRoutes();
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Map<String, Object> getAllRoutes() {
        Collection<RouteConfig> all = routeConfigRepository.findAll();
        List<Map<String, Object>> routes = new ArrayList<>();
        for (RouteConfig config : all) {
            routes.add(toMap(config));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Routes", routes);
        return result;
    }

    private Map<String, Object> getRoutesForPath(String path) throws RouteNotFoundException {
        Map<String, RouteConfig> byPath = routeConfigRepository.findByPath(path);
        if (byPath.isEmpty()) {
            throw new RouteNotFoundException(path);
        }
        List<Map<String, Object>> routes = new ArrayList<>();
        for (RouteConfig config : byPath.values()) {
            routes.add(toMap(config));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Routes", routes);
        return result;
    }

    private static Map<String, Object> toMap(RouteConfig config) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("Path", config.path());
        map.put("Method", config.method());
        map.put("TargetService", config.targetService());
        map.put("Version", config.version());
        map.put("Headers", config.headers());
        return map;
    }
}

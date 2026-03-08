package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.RouteEntry;
import com.mycloud.vpc.intent.RouteDomain;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Serializes a {@link RouteDomain} to a JSON string.
 *
 * <p>Requirements: 4.8, 4.9
 */
public final class RouteDomainSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(RouteDomain routeDomain) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("routeDomainId", routeDomain.routeDomainId());
        map.put("virtualNetworkId", routeDomain.virtualNetworkId());
        map.put("routes", serializeRoutes(routeDomain.routes()));
        map.put("isDefault", routeDomain.isDefault());
        map.put("createdAt", routeDomain.createdAt());
        return jsonSerializer.serialize(map);
    }

    private List<Map<String, Object>> serializeRoutes(List<RouteEntry> routes) {
        return routes.stream()
                .map(this::serializeRoute)
                .collect(Collectors.toList());
    }

    private Map<String, Object> serializeRoute(RouteEntry route) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("destinationCidr", route.destinationCidr().cidr());
        m.put("nextHopType", route.nextHop().type().name());
        m.put("targetId", route.nextHop().targetId());
        return m;
    }
}

package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.NextHopIntent;
import com.mycloud.vpc.intent.NextHopType;
import com.mycloud.vpc.intent.RouteEntry;
import com.mycloud.vpc.intent.RouteDomain;
import com.mycloud.web.json.JsonParser;

import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Parses a JSON string into a {@link RouteDomain}.
 *
 * <p>Requirements: 4.8, 4.9
 */
public final class RouteDomainParser {

    private final JsonParser jsonParser = new JsonParser();

    @SuppressWarnings("unchecked")
    public RouteDomain parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);

        List<Object> rawRoutes = (List<Object>) m.get("routes");
        List<RouteEntry> routes = rawRoutes.stream()
                .map(r -> parseRoute((Map<String, Object>) r))
                .collect(Collectors.toList());

        return new RouteDomain(
                str(m, "routeDomainId"),
                str(m, "virtualNetworkId"),
                routes,
                bool(m, "isDefault"),
                lng(m, "createdAt")
        );
    }

    private RouteEntry parseRoute(Map<String, Object> m) {
        CidrBlock cidr = CidrBlock.parse(str(m, "destinationCidr"));
        NextHopType type = NextHopType.valueOf(str(m, "nextHopType"));
        String targetId = (String) m.get("targetId");
        return new RouteEntry(cidr, new NextHopIntent(type, targetId));
    }

    private static String str(Map<String, Object> m, String key) {
        return (String) m.get(key);
    }

    private static boolean bool(Map<String, Object> m, String key) {
        return (Boolean) m.get(key);
    }

    private static long lng(Map<String, Object> m, String key) {
        return ((Number) m.get(key)).longValue();
    }
}

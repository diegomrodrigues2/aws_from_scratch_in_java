package com.mycloud.web.handlers;

import com.mycloud.ratelimit.RateLimitContext;
import com.mycloud.ratelimit.RateLimitResult;
import com.mycloud.ratelimit.TierConfig;
import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.InvalidTierException;
import com.mycloud.web.ValidationException;
import com.mycloud.web.json.JsonParser;
import com.sun.net.httpserver.HttpExchange;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * HTTP handler for Rate Limiting endpoints.
 *
 * <ul>
 *   <li>GET /api/ratelimit/tiers → tier configurations</li>
 *   <li>POST /api/ratelimit/check → check rate limit for a request</li>
 * </ul>
 *
 * <p>Validates: Requirements 7.1, 7.2, 7.3
 */
public final class RateLimitHandler extends HandlerTemplate {

    private final DataPlane dataPlane;
    private final Map<String, TierConfig> tierConfigs;
    private final JsonParser jsonParser = new JsonParser();

    public RateLimitHandler(DataPlane dataPlane, Map<String, TierConfig> tierConfigs) {
        this.dataPlane = dataPlane;
        this.tierConfigs = Map.copyOf(tierConfigs);
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET", "POST");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // Routing validation handled in execute
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        // path[0]="api", path[1]="ratelimit", path[2]="tiers" or "check"
        String segment2 = params.get("path[2]"); // "tiers" or "check"
        String method = exchange.getRequestMethod().toUpperCase();

        if ("tiers".equals(segment2) && "GET".equals(method)) {
            return getTiers();
        }

        if ("check".equals(segment2) && "POST".equals(method)) {
            return checkRateLimit(exchange);
        }

        throw new ValidationException("Unknown rate limit endpoint");
    }
    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private Map<String, Object> getTiers() {
        Map<String, Object> tiersMap = new LinkedHashMap<>();
        for (Map.Entry<String, TierConfig> entry : tierConfigs.entrySet()) {
            tiersMap.put(entry.getKey(), tierConfigToMap(entry.getValue()));
        }
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Tiers", tiersMap);
        return result;
    }

    private Map<String, Object> checkRateLimit(HttpExchange exchange) throws Exception {
        String body = readRequestBody(exchange);
        Map<String, Object> bodyMap = jsonParser.parseObject(body);

        String accountId = (String) bodyMap.get("AccountId");
        String serviceName = (String) bodyMap.get("ServiceName");
        String userId = (String) bodyMap.get("UserId");
        String tier = (String) bodyMap.get("Tier");
        String orgId = (String) bodyMap.get("OrgId");

        if (accountId == null || serviceName == null || userId == null
                || tier == null || orgId == null) {
            throw new ValidationException(
                    "Body must contain AccountId, ServiceName, UserId, Tier, and OrgId");
        }

        if (!tierConfigs.containsKey(tier)) {
            throw new InvalidTierException(tier);
        }

        RateLimitContext context = new RateLimitContext(orgId, accountId, userId, serviceName, tier);
        RateLimitResult result = dataPlane.getRateLimiter().evaluate(context);

        Map<String, Object> rateLimitResult = new LinkedHashMap<>();
        rateLimitResult.put("Allowed", result.allowed());
        rateLimitResult.put("Remaining", result.remaining());
        rateLimitResult.put("Limit", result.limit());
        rateLimitResult.put("ResetAt", Instant.ofEpochMilli(result.resetAt()).toString());

        Map<String, Object> response = new LinkedHashMap<>();
        response.put("RateLimitResult", rateLimitResult);
        return response;
    }

    private static Map<String, Object> tierConfigToMap(TierConfig config) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("GlobalLimit", config.globalLimit());
        map.put("AccountLimit", config.accountLimit());
        map.put("UserLimit", config.userLimit());
        map.put("ServiceLimit", config.serviceLimit());
        return map;
    }
}

package com.mycloud.gateway.routing;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Immutable configuration for a single API route.
 *
 * <p>A route maps an HTTP method + path combination to a target service.
 * The {@code version} field captures the API version extracted from a versioned
 * path prefix (e.g. {@code /v1/users} → version {@code "v1"}, path {@code /users}).
 * The {@code headers} map holds any additional headers that should be forwarded
 * or matched for this route.
 *
 * <p>Requirements: 8.2, 8.9
 */
public record RouteConfig(
        String path,
        String method,
        String targetService,
        String version,
        Map<String, String> headers) {

    public RouteConfig {
        Objects.requireNonNull(path, "path must not be null");
        Objects.requireNonNull(method, "method must not be null");
        Objects.requireNonNull(targetService, "targetService must not be null");
        // version may be null (unversioned route)
        headers = headers != null
                ? Collections.unmodifiableMap(new HashMap<>(headers))
                : Collections.emptyMap();
    }
}

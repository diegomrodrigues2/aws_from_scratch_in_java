package com.mycloud.gateway.routing;

import com.mycloud.gateway.repository.RouteConfigRepository;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Registry of {@link RouteConfig}s, backed by a {@link RouteConfigRepository}.
 *
 * <h3>Version-aware resolution</h3>
 * Paths may carry an API-version prefix such as {@code /v1/users} or
 * {@code /v2/orders}. When resolving, the table strips the leading
 * {@code /vN} segment, looks up the canonical path, and returns the
 * {@link RouteConfig} with the {@code version} field populated.
 *
 * <h3>Wildcard method</h3>
 * A route registered with method {@code "*"} matches any HTTP method when no
 * exact-method entry exists for the resolved path.
 *
 * <p>Requirements: 8.2, 8.9
 */
public final class RouteTable {

    /** Matches an optional leading version prefix: /v1, /v2, /v123, … */
    private static final Pattern VERSION_PREFIX = Pattern.compile("^/v(\\d+)(/.*)?$");

    private final RouteConfigRepository repository;

    public RouteTable(RouteConfigRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    /**
     * Registers a route. The path is stored as-is (without version prefix);
     * callers should register canonical paths (e.g. {@code /users}).
     *
     * @param config the route configuration to register
     */
    public void register(RouteConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        repository.save(config);
    }

    /**
     * Resolves the best-matching {@link RouteConfig} for the given path and HTTP method.
     *
     * <p>Resolution steps:
     * <ol>
     *   <li>Strip any {@code /vN} prefix from {@code path} and capture the version string.</li>
     *   <li>Look up the canonical path in the repository.</li>
     *   <li>Try an exact method match (case-insensitive).</li>
     *   <li>Fall back to a wildcard {@code "*"} entry if present.</li>
     *   <li>Return {@link Optional#empty()} when no match is found.</li>
     * </ol>
     *
     * <p>When a version prefix was present the returned config has its
     * {@code version} field set to the extracted version (e.g. {@code "v1"}).
     *
     * @param path   the request path (may include a version prefix)
     * @param method the HTTP method (e.g. {@code "GET"})
     * @return the matching route config, or empty if none found
     */
    public Optional<RouteConfig> resolve(String path, String method) {
        if (path == null || method == null) return Optional.empty();

        String extractedVersion = null;
        String canonicalPath = path;

        Matcher matcher = VERSION_PREFIX.matcher(path);
        if (matcher.matches()) {
            extractedVersion = "v" + matcher.group(1);
            String rest = matcher.group(2);
            canonicalPath = (rest != null && !rest.isEmpty()) ? rest : "/";
        }

        Map<String, RouteConfig> methodMap = repository.findByPath(canonicalPath);
        if (methodMap.isEmpty()) return Optional.empty();

        String upperMethod = method.toUpperCase();
        RouteConfig config = methodMap.getOrDefault(upperMethod, methodMap.get("*"));
        if (config == null) return Optional.empty();

        if (extractedVersion != null) {
            config = new RouteConfig(
                    config.path(),
                    config.method(),
                    config.targetService(),
                    extractedVersion,
                    config.headers());
        }

        return Optional.of(config);
    }
}

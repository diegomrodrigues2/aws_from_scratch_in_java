package com.mycloud.gateway.repository;

import com.mycloud.gateway.routing.RouteConfig;

import java.util.Collection;
import java.util.Map;
import java.util.Optional;

/**
 * Persistence contract for {@link RouteConfig} entries.
 *
 * <p>Implementations are responsible for thread-safe storage and retrieval.
 * The RouteTable delegates all state management to this repository.
 *
 * <p>Requirements: 8.2, 8.9
 */
public interface RouteConfigRepository {

    /**
     * Persists or replaces a route config.
     *
     * @param config the route config to store; must not be null
     */
    void save(RouteConfig config);

    /**
     * Returns the route config for the given canonical path and HTTP method (upper-cased),
     * or empty if none exists.
     *
     * @param path   canonical path (without version prefix)
     * @param method HTTP method, upper-cased (e.g. "GET"), or "*" for wildcard
     */
    Optional<RouteConfig> findByPathAndMethod(String path, String method);

    /**
     * Returns all method entries registered for the given canonical path.
     * The returned map is method (upper-cased) → RouteConfig.
     *
     * @param path canonical path
     * @return map of method → config, empty if path not registered
     */
    Map<String, RouteConfig> findByPath(String path);

    /**
     * Returns all registered route configs.
     */
    Collection<RouteConfig> findAll();

    /**
     * Removes the route config for the given path and method.
     *
     * @param path   canonical path
     * @param method HTTP method, upper-cased
     */
    void delete(String path, String method);
}

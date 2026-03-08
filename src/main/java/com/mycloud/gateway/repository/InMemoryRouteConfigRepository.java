package com.mycloud.gateway.repository;

import com.mycloud.gateway.routing.RouteConfig;

import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * Thread-safe, in-memory implementation of {@link RouteConfigRepository}.
 *
 * <p>Uses a two-level {@link ConcurrentHashMap}: path → method → RouteConfig.
 * Suitable for single-node deployments and testing.
 *
 * <p>Requirements: 8.2, 8.9
 */
public final class InMemoryRouteConfigRepository implements RouteConfigRepository {

    /** path → (method → RouteConfig). Method keys are upper-cased. */
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, RouteConfig>> store =
            new ConcurrentHashMap<>();

    @Override
    public void save(RouteConfig config) {
        store.computeIfAbsent(config.path(), k -> new ConcurrentHashMap<>())
             .put(config.method().toUpperCase(), config);
    }

    @Override
    public Optional<RouteConfig> findByPathAndMethod(String path, String method) {
        ConcurrentHashMap<String, RouteConfig> methodMap = store.get(path);
        if (methodMap == null) return Optional.empty();
        return Optional.ofNullable(methodMap.get(method.toUpperCase()));
    }

    @Override
    public Map<String, RouteConfig> findByPath(String path) {
        ConcurrentHashMap<String, RouteConfig> methodMap = store.get(path);
        if (methodMap == null) return Collections.emptyMap();
        return Collections.unmodifiableMap(new HashMap<>(methodMap));
    }

    @Override
    public Collection<RouteConfig> findAll() {
        return store.values().stream()
                .flatMap(m -> m.values().stream())
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public void delete(String path, String method) {
        ConcurrentHashMap<String, RouteConfig> methodMap = store.get(path);
        if (methodMap != null) {
            methodMap.remove(method.toUpperCase());
            if (methodMap.isEmpty()) {
                store.remove(path, methodMap);
            }
        }
    }
}

package com.mycloud.service;

import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.APIGateway;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.ratelimit.TierConfig;

import java.util.Map;

/**
 * Holds the fully initialized {@link DataPlane} together with the repository
 * instances that web-layer handlers need as direct dependencies.
 */
public record DataPlaneContext(
        DataPlane dataPlane,
        InMemoryPolicyRepository policyRepository,
        InMemoryLockRepository lockRepository,
        InMemoryMetricsRepository metricsRepository,
        InMemoryRouteConfigRepository routeConfigRepository,
        Map<String, TierConfig> tierConfigs,
        /** Gateway sem auth — usado pelas rotas VPC dev (/app, /db) via Postman sem token. */
        APIGateway vpcDevGateway,
        /** VPC dev context with all VPC services and repositories. */
        VpcDevContext vpcDevContext
) {}

package com.mycloud.compute;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.security.iam.PolicyEnforcementPoint;

/**
 * Configuration record holding all infrastructure dependencies needed to
 * bootstrap the compute service via {@link ComputeServiceFactory}.
 */
public record ComputeServiceConfig(
        LockManager lockManager,
        ServiceRegistry serviceRegistry,
        LoadBalancer loadBalancer,
        PolicyEnforcementPoint pep,
        MetricsCollector metricsCollector,
        RouteTable routeTable,
        java.util.function.Supplier<com.mycloud.compute.vmm.VMMProviderFactory> vmmProviderFactorySupplier,
        boolean seedDemoData
) {
    /** Backward-compatible 6-arg constructor — delegates with a null supplier and seeding enabled. */
    public ComputeServiceConfig(LockManager lockManager, ServiceRegistry serviceRegistry,
            LoadBalancer loadBalancer, PolicyEnforcementPoint pep,
            MetricsCollector metricsCollector, RouteTable routeTable) {
        this(lockManager, serviceRegistry, loadBalancer, pep, metricsCollector, routeTable, null, true);
    }
}

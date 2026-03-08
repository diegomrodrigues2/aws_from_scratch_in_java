package com.mycloud.storage;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.storage.dataplane.StorageNodeAdapterFactory;

/**
 * Infrastructure dependencies required to assemble the storage module.
 */
public record StorageServiceConfig(
        LockManager lockManager,
        ServiceRegistry serviceRegistry,
        PolicyEnforcementPoint pep,
        MetricsCollector metricsCollector,
        StorageNodeAdapterFactory storageNodeAdapterFactory,
        RouteTable routeTable
) {
    public StorageServiceConfig(LockManager lockManager,
                                ServiceRegistry serviceRegistry,
                                PolicyEnforcementPoint pep,
                                MetricsCollector metricsCollector,
                                StorageNodeAdapterFactory storageNodeAdapterFactory) {
        this(lockManager, serviceRegistry, pep, metricsCollector, storageNodeAdapterFactory, null);
    }
}

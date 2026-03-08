package com.mycloud.dynamodb;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.dynamodb.storage.StorageNodeAdapterFactory;
import com.mycloud.dynamodb.storage.StorageNodeManagerFacade;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.security.iam.PolicyEnforcementPoint;

/**
 * Configuration record holding all infrastructure dependencies needed to
 * bootstrap the DynamoDB service via {@link DynamoDBServiceFactory}.
 *
 * <p>Analogous to {@code ComputeServiceConfig} — collects external dependencies
 * so the factory can wire all internal components without coupling them to each other.
 *
 * Requirements: 1.9, 2.10, NF-4.1
 */
public record DynamoDBServiceConfig(
        LockManager lockManager,
        ServiceRegistry serviceRegistry,
        PolicyEnforcementPoint pep,
        MetricsCollector metricsCollector,
        StorageNodeAdapterFactory storageNodeAdapterFactory,
        StorageNodeManagerFacade storageNodeManager
) {}

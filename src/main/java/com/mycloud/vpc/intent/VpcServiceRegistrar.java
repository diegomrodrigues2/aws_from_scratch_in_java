package com.mycloud.vpc.intent;

import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Registers the VpcService with the {@link ServiceRegistry} on initialization
 * and deregisters it on shutdown.
 *
 * <p>Requirements: 10.5
 */
public final class VpcServiceRegistrar {

    /** Service identifier used in the registry. */
    public static final String SERVICE_ID = "vpc-service";

    private static final String VERSION = "1.0.0";
    private static final String HEALTH_ENDPOINT = "/health";
    private static final String DEFAULT_HOST = "localhost";
    private static final int DEFAULT_PORT = 8080;

    private final ServiceRegistry serviceRegistry;
    private final String instanceId;

    public VpcServiceRegistrar(ServiceRegistry serviceRegistry) {
        this.serviceRegistry = Objects.requireNonNull(serviceRegistry, "serviceRegistry must not be null");
        this.instanceId = UUID.randomUUID().toString();
    }

    /**
     * Registers the VpcService instance with the ServiceRegistry.
     * The instance is marked HEALTHY immediately upon registration.
     */
    public void register() {
        ServiceInstance instance = new ServiceInstance(
                SERVICE_ID,
                instanceId,
                DEFAULT_HOST,
                DEFAULT_PORT,
                VERSION,
                HEALTH_ENDPOINT,
                Map.of("plane", "intent", "module", "vpc"),
                HealthStatus.HEALTHY);
        serviceRegistry.register(instance);
    }

    /**
     * Deregisters the VpcService instance from the ServiceRegistry.
     * Should be called on graceful shutdown.
     */
    public void deregister() {
        serviceRegistry.deregister(SERVICE_ID, instanceId);
    }

    /** Returns the instance ID assigned to this registrar. */
    public String getInstanceId() {
        return instanceId;
    }
}

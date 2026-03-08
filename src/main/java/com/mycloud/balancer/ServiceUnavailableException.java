package com.mycloud.balancer;

/**
 * Thrown by {@link LoadBalancer} when no healthy instance is available for a service.
 *
 * <p>Corresponds to HTTP 503 Service Unavailable.
 *
 * <p>Requirements: 7.6
 */
public class ServiceUnavailableException extends Exception {

    private final String serviceName;

    /**
     * Creates a new exception for the given service.
     *
     * @param serviceName the name of the service with no available instances
     */
    public ServiceUnavailableException(String serviceName) {
        super("No healthy instance available for service: " + serviceName);
        this.serviceName = serviceName;
    }

    /**
     * Returns the name of the service that had no healthy instances.
     *
     * @return service name
     */
    public String getServiceName() {
        return serviceName;
    }
}

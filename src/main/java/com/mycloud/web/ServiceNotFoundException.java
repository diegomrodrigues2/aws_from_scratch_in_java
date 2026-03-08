package com.mycloud.web;

/**
 * Thrown when a requested service or instance does not exist in the ServiceRegistry.
 */
public class ServiceNotFoundException extends NotFoundException {

    public ServiceNotFoundException(String serviceId) {
        super("ServiceNotFoundException", "Service '" + serviceId + "' not found");
    }
}

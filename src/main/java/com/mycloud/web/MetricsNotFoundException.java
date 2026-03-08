package com.mycloud.web;

/**
 * Thrown when no metrics are registered for the requested service name.
 */
public class MetricsNotFoundException extends NotFoundException {

    public MetricsNotFoundException(String serviceName) {
        super("MetricsNotFoundException", "No metrics found for service '" + serviceName + "'");
    }
}

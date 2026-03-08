package com.mycloud.web;

/**
 * Thrown when no gateway routes are configured for the requested path.
 */
public class RouteNotFoundException extends NotFoundException {

    public RouteNotFoundException(String path) {
        super("RouteNotFoundException", "No routes configured for path '" + path + "'");
    }
}

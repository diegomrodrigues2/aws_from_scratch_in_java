package com.mycloud.gateway.routing;

/**
 * Thrown when a JSON string cannot be parsed into a list of {@link RouteConfig}s.
 *
 * <p>Includes the route identifier (path or array index) and the field name
 * that caused the problem, satisfying Requirement 8.13.
 */
public class RouteConfigParseException extends Exception {

    private final String routeIdentifier;
    private final String fieldName;

    /**
     * @param routeIdentifier the path or zero-based array index of the offending route
     * @param fieldName       the name of the field that is missing or invalid
     * @param message         human-readable description of the problem
     */
    public RouteConfigParseException(String routeIdentifier, String fieldName, String message) {
        super(buildMessage(routeIdentifier, fieldName, message));
        this.routeIdentifier = routeIdentifier;
        this.fieldName = fieldName;
    }

    /** Route path or array index where the problem was detected. */
    public String getRouteIdentifier() {
        return routeIdentifier;
    }

    /** Name of the field that is missing or invalid. */
    public String getFieldName() {
        return fieldName;
    }

    private static String buildMessage(String routeIdentifier, String fieldName, String detail) {
        return String.format("Route \"%s\", field \"%s\": %s", routeIdentifier, fieldName, detail);
    }
}

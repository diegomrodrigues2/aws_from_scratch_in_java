package com.mycloud.gateway.core;

/**
 * Signals an unrecoverable error during gateway pipeline processing.
 *
 * <p>Carries an HTTP status code so the gateway can translate it into a
 * proper error response without coupling filters to HTTP transport details.
 */
public class GatewayException extends Exception {

    private final int statusCode;

    public GatewayException(int statusCode, String message) {
        super(message);
        this.statusCode = statusCode;
    }

    public GatewayException(int statusCode, String message, Throwable cause) {
        super(message, cause);
        this.statusCode = statusCode;
    }

    /** HTTP status code that should be returned to the caller. */
    public int getStatusCode() { return statusCode; }
}

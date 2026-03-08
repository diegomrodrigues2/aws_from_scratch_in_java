package com.mycloud.security.interservice;

/**
 * Thrown when inter-service authentication fails.
 *
 * <p>REQ 13.5 — invalid or absent credentials must be rejected with an authentication error.
 */
public class InterServiceAuthException extends Exception {

    public InterServiceAuthException(String message) {
        super(message);
    }

    public InterServiceAuthException(String message, Throwable cause) {
        super(message, cause);
    }
}

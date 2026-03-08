package com.mycloud.security.auth;

/**
 * Thrown when authentication fails due to invalid or missing credentials.
 */
public class AuthenticationException extends Exception {

    public AuthenticationException(String message) {
        super(message);
    }

    public AuthenticationException(String message, Throwable cause) {
        super(message, cause);
    }
}

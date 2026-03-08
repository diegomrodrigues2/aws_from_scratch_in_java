package com.mycloud.security.auth;

/**
 * Thrown when a JWT string cannot be parsed due to invalid format or content.
 */
public class JWTParseException extends Exception {

    public JWTParseException(String message) {
        super(message);
    }

    public JWTParseException(String message, Throwable cause) {
        super(message, cause);
    }
}

package com.mycloud.security.iam;

/**
 * Thrown by the {@link PolicyEnforcementPoint} when an authorization request is denied.
 */
public class AccessDeniedException extends Exception {

    public AccessDeniedException(String message) {
        super(message);
    }
}

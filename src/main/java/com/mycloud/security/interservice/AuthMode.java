package com.mycloud.security.interservice;

/**
 * Authentication mode for inter-service communication.
 *
 * <p>REQ 13.1 — mTLS mutual authentication.
 * <p>REQ 13.2 — short-lived JWT tokens (default TTL 5 minutes).
 */
public enum AuthMode {

    /** Mutual TLS: both sides present and verify X.509 certificates. */
    MTLS,

    /** Short-lived JWT issued by AuthenticationService for a ServicePrincipal. */
    JWT_SHORT_LIVED
}

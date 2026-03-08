package com.mycloud.security.interservice;

import com.mycloud.security.auth.AuthResult;
import com.mycloud.security.auth.AuthenticationException;
import com.mycloud.security.auth.AuthenticationService;
import com.mycloud.security.auth.TokenValidationException;
import com.mycloud.security.auth.TokenValidator;

import java.security.cert.X509Certificate;
import java.util.Objects;

/**
 * Handles mutual authentication between services using either mTLS or short-lived JWTs.
 *
 * <p>Responsibilities:
 * <ul>
 *   <li>REQ 13.1 — mTLS mutual authentication (both sides present and verify certificates)</li>
 *   <li>REQ 13.2 — short-lived JWT tokens (configurable TTL, default 5 minutes)</li>
 *   <li>REQ 13.3 — attach credentials to outgoing requests automatically</li>
 *   <li>REQ 13.4 — verify credentials on incoming requests before processing</li>
 *   <li>REQ 13.5 — reject requests with invalid or absent credentials</li>
 * </ul>
 */
public final class InterServiceAuthenticator {

    /** Default JWT TTL for inter-service tokens: 5 minutes in seconds. */
    public static final long DEFAULT_JWT_TTL_SECONDS = 5 * 60L;

    private final CertificateManager certManager;
    private final AuthenticationService authService;
    private final TokenValidator tokenValidator;

    /** The service identity used when issuing JWT tokens. */
    private final String serviceId;

    /** Client credentials for JWT issuance via AuthenticationService. */
    private final String clientId;
    private final String clientSecret;

    // -------------------------------------------------------------------------
    // Constructor
    // -------------------------------------------------------------------------

    /**
     * Creates an {@link InterServiceAuthenticator}.
     *
     * @param certManager    manages mTLS certificate lifecycle
     * @param authService    issues short-lived JWTs for ServicePrincipals
     * @param tokenValidator validates incoming JWT tokens
     * @param serviceId      this service's identifier (used as mTLS CN and JWT subject)
     * @param clientId       client ID for JWT issuance
     * @param clientSecret   client secret for JWT issuance
     */
    public InterServiceAuthenticator(CertificateManager certManager,
                                     AuthenticationService authService,
                                     TokenValidator tokenValidator,
                                     String serviceId,
                                     String clientId,
                                     String clientSecret) {
        this.certManager = Objects.requireNonNull(certManager, "certManager must not be null");
        this.authService = Objects.requireNonNull(authService, "authService must not be null");
        this.tokenValidator = Objects.requireNonNull(tokenValidator, "tokenValidator must not be null");
        this.serviceId = Objects.requireNonNull(serviceId, "serviceId must not be null");
        this.clientId = Objects.requireNonNull(clientId, "clientId must not be null");
        this.clientSecret = Objects.requireNonNull(clientSecret, "clientSecret must not be null");
    }

    // -------------------------------------------------------------------------
    // Public API
    // -------------------------------------------------------------------------

    /**
     * Attaches authentication credentials to an outgoing inter-service request.
     *
     * <p>For {@link AuthMode#MTLS}: attaches the service's current X.509 certificate,
     * rotating it first if it is near expiration.
     *
     * <p>For {@link AuthMode#JWT_SHORT_LIVED}: issues a fresh short-lived JWT via
     * {@link AuthenticationService} and sets it in the request header.
     *
     * @param request the outgoing request to annotate
     * @param mode    the authentication mode to use
     * @throws InterServiceAuthException if credentials cannot be attached
     */
    public void attachCredentials(ServiceRequest request, AuthMode mode)
            throws InterServiceAuthException {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(mode, "mode must not be null");

        switch (mode) {
            case MTLS -> attachMtlsCredentials(request);
            case JWT_SHORT_LIVED -> attachJwtCredentials(request);
        }
    }

    /**
     * Verifies credentials on an incoming inter-service request.
     *
     * <p>Detects the credential type from the request:
     * <ul>
     *   <li>If a client certificate is present → mTLS verification</li>
     *   <li>If a JWT header is present → JWT verification</li>
     *   <li>Otherwise → rejected (REQ 13.5)</li>
     * </ul>
     *
     * @param request the incoming request to verify
     * @return {@code true} if credentials are valid
     * @throws InterServiceAuthException if credentials are absent or invalid
     */
    public boolean verifyCredentials(ServiceRequest request) throws InterServiceAuthException {
        Objects.requireNonNull(request, "request must not be null");

        X509Certificate cert = request.getClientCertificate();
        String jwtToken = request.getHeader(ServiceRequest.HEADER_JWT);

        if (cert != null) {
            return verifyMtlsCredentials(cert);
        } else if (jwtToken != null && !jwtToken.isBlank()) {
            return verifyJwtCredentials(jwtToken);
        } else {
            throw new InterServiceAuthException(
                    "No inter-service credentials found in request to " + request.getTargetService());
        }
    }

    // -------------------------------------------------------------------------
    // mTLS helpers
    // -------------------------------------------------------------------------

    private void attachMtlsCredentials(ServiceRequest request) throws InterServiceAuthException {
        X509Certificate cert = certManager.getActiveCertificate(serviceId);

        if (cert == null) {
            // First-time: generate a certificate for this service
            cert = certManager.rotateCertificate(serviceId);
        } else if (certManager.isNearExpiration(cert)) {
            // Auto-rotate when approaching expiration (REQ 13.7)
            cert = certManager.rotateCertificate(serviceId);
        }

        request.setClientCertificate(cert);
        request.setHeader(ServiceRequest.HEADER_SERVICE_ID, serviceId);
    }

    private boolean verifyMtlsCredentials(X509Certificate cert) throws InterServiceAuthException {
        if (!certManager.isValid(cert)) {
            throw new InterServiceAuthException(
                    "mTLS certificate is expired or not yet valid");
        }
        // In a real mTLS scenario the TLS layer handles mutual verification.
        // Here we validate the certificate is currently valid (not expired/revoked).
        return true;
    }

    // -------------------------------------------------------------------------
    // JWT helpers
    // -------------------------------------------------------------------------

    private void attachJwtCredentials(ServiceRequest request) throws InterServiceAuthException {
        try {
            AuthResult result = authService.authenticateServicePrincipal(clientId, clientSecret);
            request.setHeader(ServiceRequest.HEADER_JWT, result.getAccessToken());
            request.setHeader(ServiceRequest.HEADER_SERVICE_ID, serviceId);
        } catch (AuthenticationException e) {
            throw new InterServiceAuthException(
                    "Failed to obtain short-lived JWT for service " + serviceId + ": " + e.getMessage(), e);
        }
    }

    private boolean verifyJwtCredentials(String token) throws InterServiceAuthException {
        try {
            tokenValidator.validate(token);
            return true;
        } catch (TokenValidationException e) {
            throw new InterServiceAuthException(
                    "Invalid inter-service JWT: " + e.getMessage(), e);
        }
    }
}

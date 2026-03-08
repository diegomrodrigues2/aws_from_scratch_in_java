package com.mycloud.security.interservice;

import java.security.cert.X509Certificate;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Represents an inter-service request carrying authentication credentials.
 *
 * <p>Credentials are attached by {@link InterServiceAuthenticator#attachCredentials} and
 * verified by {@link InterServiceAuthenticator#verifyCredentials}.
 *
 * <p>REQ 13.3 — credentials (mTLS cert or JWT) are attached to the request.
 * <p>REQ 13.4 — credentials are verified before processing.
 */
public final class ServiceRequest {

    /** Header key used to carry a short-lived JWT token. */
    public static final String HEADER_JWT = "X-Service-Token";

    /** Header key used to carry the service identifier for mTLS mode. */
    public static final String HEADER_SERVICE_ID = "X-Service-Id";

    private final String targetService;
    private final Map<String, String> headers;

    /** mTLS client certificate attached to this request (may be null). */
    private X509Certificate clientCertificate;

    public ServiceRequest(String targetService) {
        this.targetService = Objects.requireNonNull(targetService, "targetService must not be null");
        this.headers = new HashMap<>();
    }

    public String getTargetService() {
        return targetService;
    }

    public void setHeader(String key, String value) {
        headers.put(
                Objects.requireNonNull(key, "header key must not be null"),
                Objects.requireNonNull(value, "header value must not be null"));
    }

    public String getHeader(String key) {
        return headers.get(key);
    }

    public Map<String, String> getHeaders() {
        return Collections.unmodifiableMap(headers);
    }

    public X509Certificate getClientCertificate() {
        return clientCertificate;
    }

    public void setClientCertificate(X509Certificate certificate) {
        this.clientCertificate = certificate;
    }
}

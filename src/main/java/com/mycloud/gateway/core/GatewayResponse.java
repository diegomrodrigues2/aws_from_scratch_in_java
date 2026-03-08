package com.mycloud.gateway.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Represents the response produced by the API Gateway pipeline.
 *
 * <p>Filters may set the status code, headers and body at any point in the
 * chain. Once a filter writes a terminal response (e.g. 401, 403, 429) it
 * should NOT call {@code chain.doFilter()} so subsequent filters are skipped.
 */
public final class GatewayResponse {

    private int statusCode;
    private final Map<String, String> headers;
    private byte[] body;

    public GatewayResponse() {
        this.statusCode = 200;
        this.headers = new HashMap<>();
        this.body = new byte[0];
    }

    public int getStatusCode() { return statusCode; }
    public void setStatusCode(int statusCode) { this.statusCode = statusCode; }

    public Map<String, String> getHeaders() {
        return Collections.unmodifiableMap(headers);
    }

    public void setHeader(String name, String value) {
        headers.put(
                Objects.requireNonNull(name, "name must not be null"),
                Objects.requireNonNull(value, "value must not be null"));
    }

    public byte[] getBody() { return body.clone(); }

    public void setBody(byte[] body) {
        this.body = body != null ? body.clone() : new byte[0];
    }

    public void setBody(String body) {
        this.body = body != null ? body.getBytes(java.nio.charset.StandardCharsets.UTF_8) : new byte[0];
    }
}

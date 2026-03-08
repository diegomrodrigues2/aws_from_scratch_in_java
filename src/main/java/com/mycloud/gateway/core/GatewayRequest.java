package com.mycloud.gateway.core;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Represents an inbound request to the API Gateway.
 *
 * <p>Carries the HTTP method, path, headers, body and any attributes set by
 * filters during pipeline processing (e.g. the validated JWT payload).
 */
public final class GatewayRequest {

    private final String method;
    private final String path;
    private final Map<String, String> headers;
    private final byte[] body;
    /** Mutable attribute bag shared across filters in the same request. */
    private final Map<String, Object> attributes;

    public GatewayRequest(String method, String path, Map<String, String> headers, byte[] body) {
        this.method = Objects.requireNonNull(method, "method must not be null");
        this.path = Objects.requireNonNull(path, "path must not be null");
        this.headers = Collections.unmodifiableMap(
                new HashMap<>(Objects.requireNonNull(headers, "headers must not be null")));
        this.body = body != null ? body.clone() : new byte[0];
        this.attributes = new HashMap<>();
    }

    public String getMethod() { return method; }
    public String getPath() { return path; }
    public Map<String, String> getHeaders() { return headers; }
    public byte[] getBody() { return body.clone(); }

    /** Returns the header value for the given name (case-insensitive). */
    public String getHeader(String name) {
        if (name == null) return null;
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey().equalsIgnoreCase(name)) {
                return entry.getValue();
            }
        }
        return null;
    }

    /** Stores a filter-scoped attribute (e.g. parsed JWT payload). */
    public void setAttribute(String key, Object value) {
        attributes.put(Objects.requireNonNull(key, "key must not be null"), value);
    }

    /** Retrieves a filter-scoped attribute previously set by an upstream filter. */
    public Object getAttribute(String key) {
        return attributes.get(key);
    }
}

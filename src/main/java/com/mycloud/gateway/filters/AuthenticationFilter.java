package com.mycloud.gateway.filters;

import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.security.auth.JWTPayload;
import com.mycloud.security.auth.TokenValidationException;
import com.mycloud.security.auth.TokenValidator;

import java.util.Objects;

/**
 * Validates the JWT Bearer token present in the {@code Authorization} header.
 *
 * <p>On success the validated {@link JWTPayload} is stored as the request
 * attribute {@value #ATTR_JWT_PAYLOAD} so downstream filters can access it
 * without re-parsing the token.
 *
 * <p>On failure the filter writes HTTP 401 and does NOT call the chain.
 *
 * <p>Requirements: 8.3, 8.4
 */
public final class AuthenticationFilter implements GatewayFilter {

    /** Request attribute key under which the validated payload is stored. */
    public static final String ATTR_JWT_PAYLOAD = "jwt.payload";

    static final int ORDER = 10;

    private final TokenValidator tokenValidator;

    public AuthenticationFilter(TokenValidator tokenValidator) {
        this.tokenValidator = Objects.requireNonNull(tokenValidator, "tokenValidator must not be null");
    }

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        String authHeader = request.getHeader("Authorization");
        String token = extractBearerToken(authHeader);

        if (token == null) {
            reject(response, "Missing or malformed Authorization header");
            return;
        }

        JWTPayload payload;
        try {
            payload = tokenValidator.validate(token);
        } catch (TokenValidationException e) {
            reject(response, "Authentication failed: " + e.getMessage());
            return;
        }

        request.setAttribute(ATTR_JWT_PAYLOAD, payload);
        chain.doFilter(request, response);
    }

    @Override
    public int getOrder() { return ORDER; }

    // ── private helpers ───────────────────────────────────────────────────────

    private String extractBearerToken(String authHeader) {
        if (authHeader == null || !authHeader.startsWith("Bearer ")) {
            return null;
        }
        String token = authHeader.substring(7).trim();
        return token.isEmpty() ? null : token;
    }

    private void reject(GatewayResponse response, String message) {
        response.setStatusCode(401);
        response.setBody(message);
    }
}

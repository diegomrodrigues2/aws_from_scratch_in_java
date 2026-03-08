package com.mycloud.gateway.filters;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;
import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.security.auth.JWTPayload;
import com.mycloud.security.iam.AccessDeniedException;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.Collections;
import java.util.Objects;
import java.util.Set;

/**
 * Enforces authorization by consulting the PEP/PDP for the authenticated principal.
 *
 * <p>Expects {@link AuthenticationFilter#ATTR_JWT_PAYLOAD} to be set on the request.
 * Derives the action from the HTTP method and the resource URN from the request path.
 *
 * <p>On denial the filter writes HTTP 403 and does NOT call the chain.
 *
 * <p>Requirements: 8.5, 8.6
 */
public final class AuthorizationFilter implements GatewayFilter {

    static final int ORDER = 20;

    private final PolicyEnforcementPoint pep;

    public AuthorizationFilter(PolicyEnforcementPoint pep) {
        this.pep = Objects.requireNonNull(pep, "pep must not be null");
    }

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        JWTPayload payload = (JWTPayload) request.getAttribute(AuthenticationFilter.ATTR_JWT_PAYLOAD);
        if (payload == null) {
            response.setStatusCode(401);
            response.setBody("Unauthenticated: no JWT payload in request");
            return;
        }

        Principal principal = payloadToPrincipal(payload);
        String action = methodToAction(request.getMethod());
        URN resource = pathToUrn(request.getPath(), payload.getOrgId(), payload.getAccountId());

        AuthorizationRequest authzRequest = new AuthorizationRequest(
                principal, action, resource, Collections.emptyMap());

        try {
            pep.enforce(authzRequest);
        } catch (AccessDeniedException e) {
            response.setStatusCode(403);
            response.setBody("Forbidden: " + e.getMessage());
            return;
        }

        chain.doFilter(request, response);
    }

    @Override
    public int getOrder() { return ORDER; }

    // ── private helpers ───────────────────────────────────────────────────────

    private Principal payloadToPrincipal(JWTPayload payload) {
        return new Principal() {
            @Override public String getId() { return payload.getSub(); }
            @Override public String getAccountId() { return payload.getAccountId(); }
            @Override public String getOrgId() { return payload.getOrgId(); }
            @Override public Set<String> getRoles() { return payload.getRoles(); }
        };
    }

    private String methodToAction(String method) {
        return "gateway:" + method.toUpperCase();
    }

    private URN pathToUrn(String path, String orgId, String accountId) {
        // Derive a resource URN from the request path for policy evaluation.
        // The path is used as the resourceId; resource type is "api".
        String resourceId = path.replaceAll("^/+", "").replace('/', ':');
        if (resourceId.isEmpty()) resourceId = "root";
        return new URN(orgId, accountId, "api", resourceId);
    }
}

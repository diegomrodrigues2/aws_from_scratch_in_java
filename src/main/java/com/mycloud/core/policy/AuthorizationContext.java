package com.mycloud.core.policy;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Holds all contextual data available during ABAC condition evaluation.
 * Includes the action, resource, principal attributes, and environment attributes
 * (e.g. source IP, current time).
 */
public final class AuthorizationContext {

    private final Principal principal;
    private final String action;
    private final URN resource;
    private final Map<String, String> principalAttributes;
    private final Map<String, String> environmentAttributes;

    public AuthorizationContext(Principal principal,
                                String action,
                                URN resource,
                                Map<String, String> principalAttributes,
                                Map<String, String> environmentAttributes) {
        this.principal = Objects.requireNonNull(principal, "principal must not be null");
        this.action = Objects.requireNonNull(action, "action must not be null");
        this.resource = Objects.requireNonNull(resource, "resource must not be null");
        this.principalAttributes = Collections.unmodifiableMap(
                new HashMap<>(Objects.requireNonNull(principalAttributes, "principalAttributes must not be null")));
        this.environmentAttributes = Collections.unmodifiableMap(
                new HashMap<>(Objects.requireNonNull(environmentAttributes, "environmentAttributes must not be null")));
    }

    public Principal getPrincipal() {
        return principal;
    }

    public String getAction() {
        return action;
    }

    public URN getResource() {
        return resource;
    }

    public Map<String, String> getPrincipalAttributes() {
        return principalAttributes;
    }

    public Map<String, String> getEnvironmentAttributes() {
        return environmentAttributes;
    }

    /** Convenience: look up an attribute from either principal or environment maps. */
    public String getAttribute(String key) {
        String value = principalAttributes.get(key);
        return value != null ? value : environmentAttributes.get(key);
    }
}

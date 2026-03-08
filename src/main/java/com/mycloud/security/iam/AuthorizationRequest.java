package com.mycloud.security.iam;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Represents an authorization request: who wants to do what on which resource.
 * The {@code context} map carries environment attributes (e.g. source IP, time)
 * used for ABAC condition evaluation.
 */
public record AuthorizationRequest(
        Principal principal,
        String action,
        URN resource,
        Map<String, String> context) {

    public AuthorizationRequest {
        Objects.requireNonNull(principal, "principal must not be null");
        Objects.requireNonNull(action, "action must not be null");
        Objects.requireNonNull(resource, "resource must not be null");
        context = Collections.unmodifiableMap(new HashMap<>(
                Objects.requireNonNull(context, "context must not be null")));
    }
}

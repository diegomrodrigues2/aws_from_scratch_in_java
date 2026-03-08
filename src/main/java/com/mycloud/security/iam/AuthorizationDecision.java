package com.mycloud.security.iam;

import com.mycloud.core.policy.Effect;

import java.util.Objects;

/**
 * The result of a PDP evaluation: an {@link Effect} and a human-readable reason.
 */
public record AuthorizationDecision(Effect effect, String reason) {

    public AuthorizationDecision {
        Objects.requireNonNull(effect, "effect must not be null");
        Objects.requireNonNull(reason, "reason must not be null");
    }
}

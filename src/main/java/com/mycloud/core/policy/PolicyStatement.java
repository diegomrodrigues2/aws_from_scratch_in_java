package com.mycloud.core.policy;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * A single rule within a {@link Policy}.
 * Specifies an {@link Effect} for a set of actions on a set of resource URN patterns,
 * with an optional ABAC {@link PolicyCondition}.
 */
public final class PolicyStatement {

    private final Effect effect;
    private final Set<String> actions;    // e.g. "s3:GetObject", "ec2:*"
    private final Set<String> resources;  // URN patterns with wildcards, e.g. "urn:mycloud:org1:*:s3:*"
    private final PolicyCondition condition; // nullable — only evaluated for ABAC

    public PolicyStatement(Effect effect,
                           Set<String> actions,
                           Set<String> resources,
                           PolicyCondition condition) {
        this.effect = Objects.requireNonNull(effect, "effect must not be null");
        this.actions = Collections.unmodifiableSet(
                new HashSet<>(Objects.requireNonNull(actions, "actions must not be null")));
        this.resources = Collections.unmodifiableSet(
                new HashSet<>(Objects.requireNonNull(resources, "resources must not be null")));
        this.condition = condition; // nullable
    }

    public Effect getEffect() {
        return effect;
    }

    public Set<String> getActions() {
        return actions;
    }

    public Set<String> getResources() {
        return resources;
    }

    /** Returns the ABAC condition, or {@code null} if this statement has no condition. */
    public PolicyCondition getCondition() {
        return condition;
    }

    public boolean hasCondition() {
        return condition != null;
    }
}

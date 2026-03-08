package com.mycloud.core.policy;

/**
 * A condition that can be evaluated against an {@link AuthorizationContext}.
 * Used for ABAC (Attribute-Based Access Control) policy evaluation.
 */
public interface PolicyCondition {

    /**
     * Evaluates this condition against the given context.
     *
     * @param context the authorization context containing principal, resource, and environment data
     * @return {@code true} if the condition is satisfied, {@code false} otherwise
     */
    boolean evaluate(AuthorizationContext context);
}

package com.mycloud.security.iam;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URNCodec;
import com.mycloud.core.policy.AuthorizationContext;
import com.mycloud.core.policy.Effect;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.PolicyRepository;

import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Policy Decision Point (PDP): evaluates authorization requests against attached policies.
 *
 * <p>Evaluation algorithm (deny-by-default):
 * <ol>
 *   <li>Collect all applicable policies for the principal (direct + all assigned roles).</li>
 *   <li>If any matching statement has effect DENY → return DENY immediately.</li>
 *   <li>If any matching statement has effect ALLOW (with conditions satisfied) → return ALLOW.</li>
 *   <li>Default → DENY.</li>
 * </ol>
 *
 * <p>Supports RBAC (union of permissions from multiple roles) and ABAC (CompositeCondition).
 */
public final class PolicyDecisionPoint {

    private final PolicyRepository policyRepository;

    public PolicyDecisionPoint(PolicyRepository policyRepository) {
        this.policyRepository = Objects.requireNonNull(policyRepository, "policyRepository must not be null");
    }

    /**
     * Evaluates the authorization request and returns a decision.
     *
     * @param request the authorization request (principal, action, resource, context)
     * @return ALLOW or DENY with a reason
     */
    public AuthorizationDecision evaluate(AuthorizationRequest request) {
        Objects.requireNonNull(request, "request must not be null");

        Set<Policy> applicablePolicies = collectApplicablePolicies(request.principal());
        AuthorizationContext context = buildContext(request);
        String resourceUrn = URNCodec.format(request.resource());

        boolean anyAllow = false;

        for (Policy policy : applicablePolicies) {
            for (PolicyStatement statement : policy.getStatements()) {
                if (!matchesAction(statement, request.action())) {
                    continue;
                }
                if (!matchesResource(statement, resourceUrn)) {
                    continue;
                }
                if (statement.hasCondition() && !statement.getCondition().evaluate(context)) {
                    continue;
                }

                // Explicit DENY wins immediately (req 2.2)
                if (statement.getEffect() == Effect.DENY) {
                    return new AuthorizationDecision(Effect.DENY,
                            "Explicit deny in policy '" + policy.getName() + "'");
                }

                anyAllow = true;
            }
        }

        if (anyAllow) {
            return new AuthorizationDecision(Effect.ALLOW, "Access granted by policy");
        }

        // Deny-by-default (req 2.3)
        return new AuthorizationDecision(Effect.DENY, "No policy grants access (deny-by-default)");
    }

    /**
     * Collects all policies applicable to the principal:
     * direct principal policies + union of all role policies (req 2.4, 2.6).
     */
    private Set<Policy> collectApplicablePolicies(Principal principal) {
        Set<Policy> policies = new HashSet<>();

        policies.addAll(policyRepository.findByPrincipalId(principal.getId()));

        // RBAC: union of permissions from all assigned roles (req 2.6)
        for (String role : principal.getRoles()) {
            policies.addAll(policyRepository.findByRole(role));
        }

        return policies;
    }

    private AuthorizationContext buildContext(AuthorizationRequest request) {
        return new AuthorizationContext(
                request.principal(),
                request.action(),
                request.resource(),
                extractPrincipalAttributes(request.principal()),
                request.context()
        );
    }

    private Map<String, String> extractPrincipalAttributes(Principal principal) {
        // User may carry ABAC attributes; fall back to empty map for other principal types
        if (principal instanceof com.mycloud.core.identity.User user) {
            return user.getAttributes();
        }
        return Map.of();
    }

    /** Checks whether the statement covers the requested action (supports wildcard '*'). */
    private boolean matchesAction(PolicyStatement statement, String action) {
        for (String pattern : statement.getActions()) {
            if (globMatches(pattern, action)) {
                return true;
            }
        }
        return false;
    }

    /** Checks whether the statement covers the requested resource URN (supports glob wildcards). */
    private boolean matchesResource(PolicyStatement statement, String resourceUrn) {
        for (String pattern : statement.getResources()) {
            if (globMatches(pattern, resourceUrn)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Simple glob-style matcher supporting '*' (matches any sequence of characters)
     * and '?' (matches any single character).
     */
    static boolean globMatches(String pattern, String text) {
        return globMatchesRecursive(pattern, 0, text, 0);
    }

    private static boolean globMatchesRecursive(String pattern, int pi, String text, int ti) {
        while (pi < pattern.length() && ti < text.length()) {
            char p = pattern.charAt(pi);
            if (p == '*') {
                // Skip consecutive stars
                while (pi < pattern.length() && pattern.charAt(pi) == '*') {
                    pi++;
                }
                if (pi == pattern.length()) {
                    return true; // trailing '*' matches everything
                }
                // Try matching the rest of the pattern at every position in text
                while (ti < text.length()) {
                    if (globMatchesRecursive(pattern, pi, text, ti)) {
                        return true;
                    }
                    ti++;
                }
                return false;
            } else if (p == '?' || p == text.charAt(ti)) {
                pi++;
                ti++;
            } else {
                return false;
            }
        }

        // Consume any trailing stars
        while (pi < pattern.length() && pattern.charAt(pi) == '*') {
            pi++;
        }

        return pi == pattern.length() && ti == text.length();
    }
}

package com.mycloud.security.iam;

import com.mycloud.core.policy.Effect;

import java.util.Objects;

/**
 * Policy Enforcement Point (PEP): intercepts requests and enforces PDP decisions.
 *
 * <p>Fail-closed behaviour (req 2.8): if the PDP throws any exception (e.g. unavailable),
 * all requests are denied with a service-unavailable error.
 */
public final class PolicyEnforcementPoint {

    private final PolicyDecisionPoint pdp;

    public PolicyEnforcementPoint(PolicyDecisionPoint pdp) {
        this.pdp = Objects.requireNonNull(pdp, "pdp must not be null");
    }

    /**
     * Evaluates the request via the PDP and throws {@link AccessDeniedException} if denied.
     *
     * @param request the authorization request to enforce
     * @throws AccessDeniedException if the request is denied or the PDP is unavailable
     */
    public void enforce(AuthorizationRequest request) throws AccessDeniedException {
        AuthorizationDecision decision;
        try {
            decision = pdp.evaluate(request);
        } catch (Exception e) {
            // Fail-closed: deny all requests when PDP is unavailable (req 2.8)
            throw new AccessDeniedException("PDP unavailable — access denied (fail-closed): " + e.getMessage());
        }

        if (decision.effect() == Effect.DENY) {
            throw new AccessDeniedException(decision.reason());
        }
    }
}

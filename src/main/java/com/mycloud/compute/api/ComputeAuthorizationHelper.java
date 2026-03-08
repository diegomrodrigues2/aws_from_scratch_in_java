package com.mycloud.compute.api;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.Map;

/**
 * Helper for enforcing IAM authorization on compute resource operations.
 * Builds URNs and AuthorizationRequests and delegates to the PolicyEnforcementPoint.
 *
 * <p>Supported resource types:
 * <ul>
 *   <li>{@code compute:instance}</li>
 *   <li>{@code compute:volume}</li>
 *   <li>{@code compute:eni}</li>
 *   <li>{@code compute:image}</li>
 *   <li>{@code compute:security-group}</li>
 * </ul>
 *
 * Requirements: 14.7
 */
public final class ComputeAuthorizationHelper {

    private static final String ORG_ID = "mycloud";

    private ComputeAuthorizationHelper() {}

    /**
     * Enforces an IAM authorization check for the given action on a compute resource.
     *
     * @param pep          the policy enforcement point (may be null — skips enforcement)
     * @param principal    the authenticated caller
     * @param action       the action name (e.g. "compute:StopInstances")
     * @param accountId    the account that owns the resource
     * @param resourceType the resource type (e.g. "compute:instance")
     * @param resourceId   the specific resource ID (or "*" for wildcard)
     * @throws com.mycloud.security.iam.AccessDeniedException if the action is denied
     */
    public static void enforceAction(PolicyEnforcementPoint pep,
                                     Principal principal,
                                     String action,
                                     String accountId,
                                     String resourceType,
                                     String resourceId) {
        if (pep == null) {
            return;
        }
        URN resource = new URN(ORG_ID, accountId, resourceType, resourceId);
        AuthorizationRequest authReq = new AuthorizationRequest(
                principal, action, resource, Map.of());
        try {
            pep.enforce(authReq);
        } catch (com.mycloud.security.iam.AccessDeniedException e) {
            throw new SecurityException("Access denied for action '" + action + "': " + e.getMessage(), e);
        }
    }
}

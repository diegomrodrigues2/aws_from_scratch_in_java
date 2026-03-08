package com.mycloud.vpc.intent;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.Map;

/**
 * Helper for enforcing IAM authorization on VPC resource operations.
 * Builds URNs and AuthorizationRequests and delegates to the PolicyEnforcementPoint.
 *
 * <p>Supported resource types:
 * <ul>
 *   <li>{@code vpc:virtual-network}</li>
 *   <li>{@code vpc:subnet}</li>
 *   <li>{@code vpc:attachment}</li>
 *   <li>{@code vpc:route-domain}</li>
 *   <li>{@code vpc:security-group}</li>
 *   <li>{@code vpc:network-acl}</li>
 * </ul>
 *
 * <p>Requirements: 10.5
 */
public final class VpcAuthorizationHelper {

    private static final String ORG_ID = "mycloud";
    private static final String RESOURCE_TYPE = "vpc:virtual-network";

    private VpcAuthorizationHelper() {}

    /**
     * Authorizes a create-style action scoped to an account (no specific resource ID yet).
     *
     * @param pep       the policy enforcement point (may be null — skips enforcement)
     * @param principal the authenticated caller
     * @param accountId the account that owns the resource
     * @param action    the action name (e.g. "vpc:CreateVirtualNetwork")
     * @throws SecurityException if the action is denied
     */
    public static void authorizeCreate(PolicyEnforcementPoint pep,
                                       Principal principal,
                                       String accountId,
                                       String action) {
        enforceAction(pep, principal, action, accountId, RESOURCE_TYPE, "*");
    }

    /**
     * Authorizes an action on a specific VPC resource.
     *
     * @param pep          the policy enforcement point (may be null — skips enforcement)
     * @param principal    the authenticated caller
     * @param accountId    the account that owns the resource
     * @param action       the action name (e.g. "vpc:DeleteVirtualNetwork")
     * @param resourceType the resource type (e.g. "vpc:subnet")
     * @param resourceId   the specific resource ID
     * @throws SecurityException if the action is denied
     */
    public static void authorizeResource(PolicyEnforcementPoint pep,
                                         Principal principal,
                                         String accountId,
                                         String action,
                                         String resourceType,
                                         String resourceId) {
        enforceAction(pep, principal, action, accountId, resourceType, resourceId);
    }

    /**
     * Core enforcement method — builds the URN and delegates to the PEP.
     * If {@code pep} is null, enforcement is skipped (useful for internal/test callers).
     */
    private static void enforceAction(PolicyEnforcementPoint pep,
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

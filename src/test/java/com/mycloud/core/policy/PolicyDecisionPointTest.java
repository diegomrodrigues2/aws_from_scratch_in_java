package com.mycloud.core.policy;

import com.mycloud.core.identity.URN;
import com.mycloud.core.identity.User;
import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.security.iam.AccessDeniedException;
import com.mycloud.security.iam.AuthorizationDecision;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for PolicyDecisionPoint (PDP) and PolicyEnforcementPoint (PEP).
 *
 * Validates: Requirements 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8
 */
class PolicyDecisionPointTest {

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private static URN urn(String resourceType, String resourceId) {
        return new URN("org1", "acc1", resourceType, resourceId);
    }

    private static User user(String id, Set<String> roles) {
        return new User(id, "acc1", "org1", roles, Map.of());
    }

    private static User userWithAttributes(String id, Set<String> roles, Map<String, String> attrs) {
        return new User(id, "acc1", "org1", roles, attrs);
    }

    private static int policyCounter = 0;

    private static Policy allowPolicy(String action, String resourcePattern) {
        PolicyStatement stmt = new PolicyStatement(
                Effect.ALLOW,
                Set.of(action),
                Set.of(resourcePattern),
                null
        );
        return new Policy("p-allow-" + policyCounter++, "AllowPolicy", List.of(stmt));
    }

    private static Policy denyPolicy(String action, String resourcePattern) {
        PolicyStatement stmt = new PolicyStatement(
                Effect.DENY,
                Set.of(action),
                Set.of(resourcePattern),
                null
        );
        return new Policy("p-deny-" + policyCounter++, "DenyPolicy", List.of(stmt));
    }

    private static PolicyDecisionPoint pdpWithPrincipalPolicy(User user, Policy policy) {
        InMemoryPolicyRepository repo = new InMemoryPolicyRepository();
        repo.save(policy);
        repo.attachToPrincipal(policy.getId(), user.getId());
        return new PolicyDecisionPoint(repo);
    }

    private static PolicyDecisionPoint pdpWithPrincipalPolicies(User user, Set<Policy> policies) {
        InMemoryPolicyRepository repo = new InMemoryPolicyRepository();
        for (Policy p : policies) {
            repo.save(p);
            repo.attachToPrincipal(p.getId(), user.getId());
        }
        return new PolicyDecisionPoint(repo);
    }

    private static PolicyDecisionPoint pdpWithRolePolicies(Map<String, Set<Policy>> rolePolicies) {
        InMemoryPolicyRepository repo = new InMemoryPolicyRepository();
        rolePolicies.forEach((role, policies) -> {
            for (Policy p : policies) {
                repo.save(p);
                repo.attachToRole(p.getId(), role);
            }
        });
        return new PolicyDecisionPoint(repo);
    }

    private static PolicyDecisionPoint pdpWithPrincipalAndRolePolicies(
            User user, Set<Policy> principalPolicies, Map<String, Set<Policy>> rolePolicies) {
        InMemoryPolicyRepository repo = new InMemoryPolicyRepository();
        for (Policy p : principalPolicies) {
            repo.save(p);
            repo.attachToPrincipal(p.getId(), user.getId());
        }
        rolePolicies.forEach((role, policies) -> {
            for (Policy p : policies) {
                repo.save(p);
                repo.attachToRole(p.getId(), role);
            }
        });
        return new PolicyDecisionPoint(repo);
    }

    private static PolicyDecisionPoint emptyPdp() {
        return new PolicyDecisionPoint(new InMemoryPolicyRepository());
    }

    private static AuthorizationRequest request(User user, String action, URN resource) {
        return new AuthorizationRequest(user, action, resource, Map.of());
    }

    // -------------------------------------------------------------------------
    // Req 2.3 — deny-by-default: no policies → DENY
    // -------------------------------------------------------------------------

    @Test
    void denyByDefault_whenNoPoliciesAttached() {
        PolicyDecisionPoint pdp = emptyPdp();
        User user = user("alice", Set.of());
        URN resource = urn("s3", "bucket1");

        AuthorizationDecision decision = pdp.evaluate(request(user, "s3:GetObject", resource));

        assertEquals(Effect.DENY, decision.effect());
    }

    @Test
    void denyByDefault_whenPoliciesExistForOtherPrincipal() {
        User alice = user("alice", Set.of());
        User bob = user("bob", Set.of());
        Policy allowBob = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:bucket1");

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(bob, allowBob);

        AuthorizationDecision decision = pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1")));

        assertEquals(Effect.DENY, decision.effect());
    }

    // -------------------------------------------------------------------------
    // Req 2.1 — basic Allow evaluation
    // -------------------------------------------------------------------------

    @Test
    void allow_whenMatchingAllowPolicyExists() {
        User alice = user("alice", Set.of());
        Policy policy = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:bucket1");
        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        AuthorizationDecision decision = pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1")));

        assertEquals(Effect.ALLOW, decision.effect());
    }

    // -------------------------------------------------------------------------
    // Req 2.2 — explicit Deny prevails over Allow
    // -------------------------------------------------------------------------

    @Test
    void deny_whenExplicitDenyAndAllowBothPresent() {
        User alice = user("alice", Set.of());
        URN resource = urn("s3", "bucket1");
        String resourceUrn = "urn:mycloud:org1:acc1:s3:bucket1";

        Policy allowPolicy = allowPolicy("s3:GetObject", resourceUrn);
        Policy denyPolicy = denyPolicy("s3:GetObject", resourceUrn);

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicies(alice, Set.of(allowPolicy, denyPolicy));

        AuthorizationDecision decision = pdp.evaluate(request(alice, "s3:GetObject", resource));

        assertEquals(Effect.DENY, decision.effect());
    }

    @Test
    void deny_whenExplicitDenyInSingleStatementWithMultipleStatements() {
        User alice = user("alice", Set.of());
        URN resource = urn("ec2", "instance1");
        String resourceUrn = "urn:mycloud:org1:acc1:ec2:instance1";

        PolicyStatement allowStmt = new PolicyStatement(Effect.ALLOW, Set.of("ec2:DescribeInstances"),
                Set.of(resourceUrn), null);
        PolicyStatement denyStmt = new PolicyStatement(Effect.DENY, Set.of("ec2:TerminateInstances"),
                Set.of(resourceUrn), null);
        Policy mixedPolicy = new Policy("p-mixed", "MixedPolicy", List.of(allowStmt, denyStmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, mixedPolicy);

        // Allowed action should be allowed
        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "ec2:DescribeInstances", resource)).effect());

        // Denied action should be denied
        assertEquals(Effect.DENY,
                pdp.evaluate(request(alice, "ec2:TerminateInstances", resource)).effect());
    }

    // -------------------------------------------------------------------------
    // Req 2.4 + 2.6 — RBAC: union of permissions from multiple roles
    // -------------------------------------------------------------------------

    @Test
    void rbac_allowWhenPermissionGrantedViaRole() {
        User alice = user("alice", Set.of("reader"));
        Policy readerPolicy = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:*");

        PolicyDecisionPoint pdp = pdpWithRolePolicies(Map.of("reader", Set.of(readerPolicy)));

        AuthorizationDecision decision = pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "any-bucket")));

        assertEquals(Effect.ALLOW, decision.effect());
    }

    @Test
    void rbac_unionOfPermissionsFromMultipleRoles() {
        User alice = user("alice", Set.of("reader", "writer"));

        Policy readerPolicy = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:*");
        Policy writerPolicy = allowPolicy("s3:PutObject", "urn:mycloud:org1:acc1:s3:*");

        PolicyDecisionPoint pdp = pdpWithRolePolicies(Map.of(
                "reader", Set.of(readerPolicy),
                "writer", Set.of(writerPolicy)
        ));

        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:PutObject", urn("s3", "bucket1"))).effect());
    }

    @Test
    void rbac_denyByDefaultWhenRoleDoesNotCoverAction() {
        User alice = user("alice", Set.of("reader"));
        Policy readerPolicy = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:*");

        PolicyDecisionPoint pdp = pdpWithRolePolicies(Map.of("reader", Set.of(readerPolicy)));

        AuthorizationDecision decision = pdp.evaluate(request(alice, "s3:PutObject", urn("s3", "bucket1")));

        assertEquals(Effect.DENY, decision.effect());
    }

    @Test
    void rbac_directPolicyAndRolePolicyCombined() {
        User alice = user("alice", Set.of("reader"));

        Policy directPolicy = allowPolicy("ec2:DescribeInstances", "urn:mycloud:org1:acc1:ec2:*");
        Policy readerPolicy = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:*");

        PolicyDecisionPoint pdp = pdpWithPrincipalAndRolePolicies(
                alice, Set.of(directPolicy), Map.of("reader", Set.of(readerPolicy)));

        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "ec2:DescribeInstances", urn("ec2", "i-001"))).effect());
        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    // -------------------------------------------------------------------------
    // Req 2.5 — ABAC: conditions evaluated at decision time
    // -------------------------------------------------------------------------

    @Test
    void abac_allowWhenConditionSatisfied() {
        User alice = userWithAttributes("alice", Set.of(), Map.of("department", "engineering"));

        PolicyCondition condition = ctx -> "engineering".equals(ctx.getAttribute("department"));
        PolicyStatement stmt = new PolicyStatement(Effect.ALLOW,
                Set.of("s3:GetObject"), Set.of("urn:mycloud:org1:acc1:s3:*"), condition);
        Policy policy = new Policy("p-abac", "AbacPolicy", List.of(stmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    @Test
    void abac_denyWhenConditionNotSatisfied() {
        User alice = userWithAttributes("alice", Set.of(), Map.of("department", "finance"));

        PolicyCondition condition = ctx -> "engineering".equals(ctx.getAttribute("department"));
        PolicyStatement stmt = new PolicyStatement(Effect.ALLOW,
                Set.of("s3:GetObject"), Set.of("urn:mycloud:org1:acc1:s3:*"), condition);
        Policy policy = new Policy("p-abac", "AbacPolicy", List.of(stmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        // Condition not satisfied → falls through to deny-by-default
        assertEquals(Effect.DENY,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    @Test
    void abac_compositeAndCondition_allowWhenAllConditionsMet() {
        User alice = userWithAttributes("alice", Set.of(),
                Map.of("department", "engineering", "clearance", "high"));

        PolicyCondition isDept = ctx -> "engineering".equals(ctx.getAttribute("department"));
        PolicyCondition hasClearance = ctx -> "high".equals(ctx.getAttribute("clearance"));
        CompositeCondition andCondition = new CompositeCondition(
                CompositeCondition.Operator.AND, List.of(isDept, hasClearance));

        PolicyStatement stmt = new PolicyStatement(Effect.ALLOW,
                Set.of("s3:GetObject"), Set.of("urn:mycloud:org1:acc1:s3:*"), andCondition);
        Policy policy = new Policy("p-and", "AndPolicy", List.of(stmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    @Test
    void abac_compositeAndCondition_denyWhenOneConditionFails() {
        User alice = userWithAttributes("alice", Set.of(),
                Map.of("department", "engineering", "clearance", "low"));

        PolicyCondition isDept = ctx -> "engineering".equals(ctx.getAttribute("department"));
        PolicyCondition hasClearance = ctx -> "high".equals(ctx.getAttribute("clearance"));
        CompositeCondition andCondition = new CompositeCondition(
                CompositeCondition.Operator.AND, List.of(isDept, hasClearance));

        PolicyStatement stmt = new PolicyStatement(Effect.ALLOW,
                Set.of("s3:GetObject"), Set.of("urn:mycloud:org1:acc1:s3:*"), andCondition);
        Policy policy = new Policy("p-and", "AndPolicy", List.of(stmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.DENY,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    @Test
    void abac_compositeOrCondition_allowWhenAnyConditionMet() {
        User alice = userWithAttributes("alice", Set.of(), Map.of("department", "finance"));

        PolicyCondition isEngineering = ctx -> "engineering".equals(ctx.getAttribute("department"));
        PolicyCondition isFinance = ctx -> "finance".equals(ctx.getAttribute("department"));
        CompositeCondition orCondition = new CompositeCondition(
                CompositeCondition.Operator.OR, List.of(isEngineering, isFinance));

        PolicyStatement stmt = new PolicyStatement(Effect.ALLOW,
                Set.of("s3:GetObject"), Set.of("urn:mycloud:org1:acc1:s3:*"), orCondition);
        Policy policy = new Policy("p-or", "OrPolicy", List.of(stmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    @Test
    void abac_compositeOrCondition_denyWhenNoConditionMet() {
        User alice = userWithAttributes("alice", Set.of(), Map.of("department", "hr"));

        PolicyCondition isEngineering = ctx -> "engineering".equals(ctx.getAttribute("department"));
        PolicyCondition isFinance = ctx -> "finance".equals(ctx.getAttribute("department"));
        CompositeCondition orCondition = new CompositeCondition(
                CompositeCondition.Operator.OR, List.of(isEngineering, isFinance));

        PolicyStatement stmt = new PolicyStatement(Effect.ALLOW,
                Set.of("s3:GetObject"), Set.of("urn:mycloud:org1:acc1:s3:*"), orCondition);
        Policy policy = new Policy("p-or", "OrPolicy", List.of(stmt));

        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.DENY,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
    }

    // -------------------------------------------------------------------------
    // Req 2.7 — PEP: throws AccessDeniedException on Deny
    // -------------------------------------------------------------------------

    @Test
    void pep_doesNotThrow_whenPdpAllows() {
        User alice = user("alice", Set.of());
        Policy policy = allowPolicy("s3:GetObject", "urn:mycloud:org1:acc1:s3:bucket1");
        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);
        PolicyEnforcementPoint pep = new PolicyEnforcementPoint(pdp);

        assertDoesNotThrow(() -> pep.enforce(request(alice, "s3:GetObject", urn("s3", "bucket1"))));
    }

    @Test
    void pep_throwsAccessDeniedException_whenPdpDenies() {
        User alice = user("alice", Set.of());
        PolicyDecisionPoint pdp = emptyPdp();
        PolicyEnforcementPoint pep = new PolicyEnforcementPoint(pdp);

        assertThrows(AccessDeniedException.class,
                () -> pep.enforce(request(alice, "s3:GetObject", urn("s3", "bucket1"))));
    }

    // -------------------------------------------------------------------------
    // Req 2.8 — PEP fail-closed: deny all when PDP is unavailable
    // -------------------------------------------------------------------------

    /**
     * Simulates PDP unavailability by passing a null request, which causes the PDP to throw
     * a NullPointerException. The PEP must catch this and convert it to AccessDeniedException
     * (fail-closed behaviour per req 2.8).
     */
    @Test
    void pep_failClosed_whenPdpThrowsDueToNullRequest() {
        PolicyDecisionPoint pdp = emptyPdp();
        PolicyEnforcementPoint pep = new PolicyEnforcementPoint(pdp);

        AccessDeniedException ex = assertThrows(AccessDeniedException.class,
                () -> pep.enforce(null));

        assertTrue(ex.getMessage().contains("PDP unavailable"),
                "PEP must report fail-closed denial when PDP throws");
    }

    @Test
    void pep_failClosed_messageContainsPdpUnavailableIndicator() {
        PolicyDecisionPoint pdp = emptyPdp();
        PolicyEnforcementPoint pep = new PolicyEnforcementPoint(pdp);

        try {
            pep.enforce(null);
            fail("Expected AccessDeniedException");
        } catch (AccessDeniedException e) {
            assertTrue(e.getMessage().startsWith("PDP unavailable"),
                    "Fail-closed message must start with 'PDP unavailable'");
        }
    }

    // -------------------------------------------------------------------------
    // Wildcard / glob matching edge cases
    // -------------------------------------------------------------------------

    @Test
    void wildcardAction_allowsAllActionsInService() {
        User alice = user("alice", Set.of());
        Policy policy = allowPolicy("s3:*", "urn:mycloud:org1:acc1:s3:*");
        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:GetObject", urn("s3", "bucket1"))).effect());
        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:PutObject", urn("s3", "bucket2"))).effect());
        assertEquals(Effect.ALLOW,
                pdp.evaluate(request(alice, "s3:DeleteObject", urn("s3", "bucket3"))).effect());
    }

    @Test
    void wildcardAction_doesNotMatchOtherService() {
        User alice = user("alice", Set.of());
        Policy policy = allowPolicy("s3:*", "urn:mycloud:org1:acc1:*:*");
        PolicyDecisionPoint pdp = pdpWithPrincipalPolicy(alice, policy);

        assertEquals(Effect.DENY,
                pdp.evaluate(request(alice, "ec2:DescribeInstances", urn("ec2", "i-001"))).effect());
    }
}

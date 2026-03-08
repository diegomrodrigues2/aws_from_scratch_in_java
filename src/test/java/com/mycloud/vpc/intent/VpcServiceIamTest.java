package com.mycloud.vpc.intent;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.policy.Effect;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for IAM integration in VpcService.
 *
 * <p>Validates that authorized callers succeed and unauthorized callers are rejected
 * with a SecurityException for mutating operations.
 *
 * <p>Requirements: 10.5
 */
class VpcServiceIamTest {

    private static final String ACCOUNT_ID = "acc-001";
    private static final String REGION = "us-east-1";

    private VpcService service;

    @BeforeEach
    void setUp() {
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        SubnetRepository subnetRepo = new InMemorySubnetRepository();
        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        RouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        SecurityGroupRepository sgRepo = new InMemorySecurityGroupRepository();
        NetworkAclRepository naclRepo = new InMemoryNetworkAclRepository();
        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        service = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager);
    }

    // ── createVirtualNetwork ──────────────────────────────────────────────────

    @Test
    void createVirtualNetwork_withoutPep_succeeds() {
        // No PEP set — authorization is skipped entirely
        VirtualNetwork vn = service.createVirtualNetwork(
                principal("user-1", "admin"), ACCOUNT_ID, "10.0.0.0/16", REGION);

        assertNotNull(vn);
        assertEquals(ACCOUNT_ID, vn.accountId());
        assertEquals("10.0.0.0/16", vn.cidrBlock().cidr());
    }

    @Test
    void createVirtualNetwork_withAuthorizedPep_succeeds() {
        service.setPolicyEnforcementPoint(buildAllowPep("admin", "vpc:*"));

        VirtualNetwork vn = service.createVirtualNetwork(
                principal("user-1", "admin"), ACCOUNT_ID, "10.0.0.0/16", REGION);

        assertNotNull(vn);
        assertEquals(ACCOUNT_ID, vn.accountId());
    }

    @Test
    void createVirtualNetwork_withUnauthorizedPep_throwsSecurityException() {
        service.setPolicyEnforcementPoint(buildDenyPep());

        assertThrows(SecurityException.class, () ->
                service.createVirtualNetwork(
                        principal("user-1", "readonly"), ACCOUNT_ID, "10.0.0.0/16", REGION));
    }

    // ── deleteVirtualNetwork ──────────────────────────────────────────────────

    @Test
    void deleteVirtualNetwork_withUnauthorizedPep_throwsSecurityException() {
        // Create the VN without PEP first
        VirtualNetwork vn = service.createVirtualNetwork(ACCOUNT_ID, "10.1.0.0/16", REGION);

        // Now wire a deny-all PEP
        service.setPolicyEnforcementPoint(buildDenyPep());

        assertThrows(SecurityException.class, () ->
                service.deleteVirtualNetwork(principal("user-1", "readonly"), vn.virtualNetworkId()));
    }

    // ── VpcServiceRegistrar ───────────────────────────────────────────────────

    @Test
    void vpcServiceRegistrar_registersWithServiceRegistry() {
        ServiceRegistry registry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);

        VpcServiceRegistrar registrar = new VpcServiceRegistrar(registry);
        registrar.register();

        assertFalse(registry.getAllInstances(VpcServiceRegistrar.SERVICE_ID).isEmpty(),
                "VpcService should be registered in the ServiceRegistry after register()");
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Principal principal(String userId, String role) {
        return new Principal() {
            @Override public String getId() { return userId; }
            @Override public String getAccountId() { return ACCOUNT_ID; }
            @Override public String getOrgId() { return "mycloud"; }
            @Override public Set<String> getRoles() { return Set.of(role); }
        };
    }

    /** Builds a PEP that allows all vpc:* actions for the given role. */
    private PolicyEnforcementPoint buildAllowPep(String role, String actionPattern) {
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        PolicyStatement statement = new PolicyStatement(
                Effect.ALLOW, Set.of(actionPattern), Set.of("*"), null);
        Policy policy = new Policy("policy-allow", "allow-vpc", List.of(statement));
        policyRepo.save(policy);
        policyRepo.attachToRole(policy.getId(), role);
        return new PolicyEnforcementPoint(new PolicyDecisionPoint(policyRepo));
    }

    /** Builds a PEP with no policies — deny-by-default for all callers. */
    private PolicyEnforcementPoint buildDenyPep() {
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        return new PolicyEnforcementPoint(new PolicyDecisionPoint(policyRepo));
    }
}

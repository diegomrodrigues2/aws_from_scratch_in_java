package com.mycloud.vpc.intent;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for SecurityGroup and NetworkAcl management in VpcService.
 *
 * <p>Requirements: 5.1, 5.6, 6.1, 6.4, 6.5
 */
class VpcServiceSecurityGroupAndNaclTest {

    private VpcService service;
    private SecurityGroupRepository sgRepo;
    private NetworkAclRepository naclRepo;
    private SubnetRepository subnetRepo;

    @BeforeEach
    void setUp() {
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        subnetRepo = new InMemorySubnetRepository();
        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        RouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        sgRepo = new InMemorySecurityGroupRepository();
        naclRepo = new InMemoryNetworkAclRepository();
        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        service = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager);
    }

    /** Creates a VirtualNetwork with CIDR "10.0.0.0/16" for use in tests. */
    private VirtualNetwork createTestVn() {
        return service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
    }

    // =========================================================================
    // SecurityGroup tests
    // =========================================================================

    @Test
    void createSecurityGroup_success() {
        VirtualNetwork vn = createTestVn();

        SecurityGroup sg = service.createSecurityGroup(vn.virtualNetworkId(), "web-sg", "Web tier SG");

        assertNotNull(sg.securityGroupId(), "securityGroupId must be non-null");
        assertEquals(vn.virtualNetworkId(), sg.virtualNetworkId(),
                "SecurityGroup must reference the correct VN");
        assertFalse(sg.isDefault(), "Custom SecurityGroup must not be the default");
        assertTrue(sg.ingressRules().isEmpty(), "New SecurityGroup must have empty ingress rules");
        assertTrue(sg.egressRules().isEmpty(), "New SecurityGroup must have empty egress rules");
        assertTrue(sgRepo.findById(sg.securityGroupId()).isPresent(),
                "SecurityGroup must be persisted in the repository");
    }

    @Test
    void addSecurityGroupRule_ingress() {
        VirtualNetwork vn = createTestVn();
        SecurityGroup sg = service.createSecurityGroup(vn.virtualNetworkId(), "web-sg", "Web tier SG");

        SecurityGroupRule rule = new SecurityGroupRule(
                "rule-1", "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);
        service.addSecurityGroupRule(sg.securityGroupId(), rule, RuleDirection.INGRESS);

        SecurityGroup updated = sgRepo.findById(sg.securityGroupId()).orElseThrow();
        assertEquals(1, updated.ingressRules().size(), "Should have exactly one ingress rule");
        assertEquals("rule-1", updated.ingressRules().get(0).ruleId());
        assertTrue(updated.egressRules().isEmpty(), "Egress rules must remain empty");
    }

    @Test
    void addSecurityGroupRule_egress() {
        VirtualNetwork vn = createTestVn();
        SecurityGroup sg = service.createSecurityGroup(vn.virtualNetworkId(), "web-sg", "Web tier SG");

        SecurityGroupRule rule = new SecurityGroupRule(
                "rule-1", "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);
        service.addSecurityGroupRule(sg.securityGroupId(), rule, RuleDirection.EGRESS);

        SecurityGroup updated = sgRepo.findById(sg.securityGroupId()).orElseThrow();
        assertEquals(1, updated.egressRules().size(), "Should have exactly one egress rule");
        assertEquals("rule-1", updated.egressRules().get(0).ruleId());
        assertTrue(updated.ingressRules().isEmpty(), "Ingress rules must remain empty");
    }

    @Test
    void addSecurityGroupRule_multipleRules() {
        VirtualNetwork vn = createTestVn();
        SecurityGroup sg = service.createSecurityGroup(vn.virtualNetworkId(), "web-sg", "Web tier SG");

        SecurityGroupRule ingress1 = new SecurityGroupRule(
                "rule-1", "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);
        SecurityGroupRule ingress2 = new SecurityGroupRule(
                "rule-2", "tcp", 443, 443, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);
        SecurityGroupRule egress1 = new SecurityGroupRule(
                "rule-3", "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);

        service.addSecurityGroupRule(sg.securityGroupId(), ingress1, RuleDirection.INGRESS);
        service.addSecurityGroupRule(sg.securityGroupId(), ingress2, RuleDirection.INGRESS);
        service.addSecurityGroupRule(sg.securityGroupId(), egress1, RuleDirection.EGRESS);

        SecurityGroup updated = sgRepo.findById(sg.securityGroupId()).orElseThrow();
        assertEquals(2, updated.ingressRules().size(), "Should have 2 ingress rules");
        assertEquals(1, updated.egressRules().size(), "Should have 1 egress rule");
    }

    @Test
    void createSecurityGroup_vnNotFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createSecurityGroup("non-existent-vn-id", "sg", "desc"));

        assertTrue(ex.getMessage().contains("non-existent-vn-id"),
                "Error message should include the unknown VN ID, got: " + ex.getMessage());
    }

    @Test
    void addSecurityGroupRule_sgNotFound_throwsException() {
        SecurityGroupRule rule = new SecurityGroupRule(
                "rule-1", "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.addSecurityGroupRule("non-existent-sg-id", rule, RuleDirection.INGRESS));

        assertTrue(ex.getMessage().contains("non-existent-sg-id"),
                "Error message should include the unknown SG ID, got: " + ex.getMessage());
    }

    // =========================================================================
    // NetworkAcl tests
    // =========================================================================

    @Test
    void createNetworkAcl_success() {
        VirtualNetwork vn = createTestVn();

        NetworkAcl nacl = service.createNetworkAcl(vn.virtualNetworkId());

        assertNotNull(nacl.networkAclId(), "networkAclId must be non-null");
        assertEquals(vn.virtualNetworkId(), nacl.virtualNetworkId(),
                "NetworkAcl must reference the correct VN");
        assertFalse(nacl.isDefault(), "Custom NetworkAcl must not be the default");
        assertTrue(nacl.ingressRules().isEmpty(), "New NetworkAcl must have empty ingress rules");
        assertTrue(nacl.egressRules().isEmpty(), "New NetworkAcl must have empty egress rules");
        assertTrue(naclRepo.findById(nacl.networkAclId()).isPresent(),
                "NetworkAcl must be persisted in the repository");
    }

    @Test
    void addNetworkAclRule_ingress() {
        VirtualNetwork vn = createTestVn();
        NetworkAcl nacl = service.createNetworkAcl(vn.virtualNetworkId());

        NetworkAclRule rule = new NetworkAclRule(
                100, RuleDirection.INGRESS, "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);
        service.addNetworkAclRule(nacl.networkAclId(), rule);

        NetworkAcl updated = naclRepo.findById(nacl.networkAclId()).orElseThrow();
        assertEquals(1, updated.ingressRules().size(), "Should have exactly one ingress rule");
        assertEquals(100, updated.ingressRules().get(0).ruleNumber());
        assertTrue(updated.egressRules().isEmpty(), "Egress rules must remain empty");
    }

    @Test
    void addNetworkAclRule_egress() {
        VirtualNetwork vn = createTestVn();
        NetworkAcl nacl = service.createNetworkAcl(vn.virtualNetworkId());

        NetworkAclRule rule = new NetworkAclRule(
                100, RuleDirection.EGRESS, "tcp", 80, 80, CidrBlock.parse("0.0.0.0/0"), RuleAction.ALLOW);
        service.addNetworkAclRule(nacl.networkAclId(), rule);

        NetworkAcl updated = naclRepo.findById(nacl.networkAclId()).orElseThrow();
        assertEquals(1, updated.egressRules().size(), "Should have exactly one egress rule");
        assertEquals(100, updated.egressRules().get(0).ruleNumber());
        assertTrue(updated.ingressRules().isEmpty(), "Ingress rules must remain empty");
    }

    @Test
    void associateSubnetToNetworkAcl_success() {
        VirtualNetwork vn = createTestVn();
        Subnet subnet = service.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");

        // Subnet starts on the default NetworkAcl
        assertEquals(vn.defaultNetworkAclId(), subnet.networkAclId(),
                "Subnet should initially use the default NetworkAcl");

        NetworkAcl customNacl = service.createNetworkAcl(vn.virtualNetworkId());
        service.associateSubnetToNetworkAcl(subnet.subnetId(), customNacl.networkAclId());

        Subnet updated = subnetRepo.findById(subnet.subnetId()).orElseThrow();
        assertEquals(customNacl.networkAclId(), updated.networkAclId(),
                "Subnet networkAclId must be updated to the custom NetworkAcl");
    }

    @Test
    void associateSubnetToNetworkAcl_differentVn_throwsException() {
        VirtualNetwork vn1 = service.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        VirtualNetwork vn2 = service.createVirtualNetwork("acct-2", "172.16.0.0/16", "us-east-1");

        Subnet subnetInVn1 = service.createSubnet(vn1.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        NetworkAcl naclInVn2 = service.createNetworkAcl(vn2.virtualNetworkId());

        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.associateSubnetToNetworkAcl(subnetInVn1.subnetId(),
                        naclInVn2.networkAclId()));

        assertTrue(ex.getMessage().toLowerCase().contains("virtualnetwork")
                        || ex.getMessage().toLowerCase().contains("virtual network")
                        || ex.getMessage().toLowerCase().contains("different"),
                "Error message should mention VirtualNetwork mismatch, got: " + ex.getMessage());
    }

    @Test
    void createNetworkAcl_vnNotFound_throwsException() {
        IllegalArgumentException ex = assertThrows(
                IllegalArgumentException.class,
                () -> service.createNetworkAcl("non-existent-vn-id"));

        assertTrue(ex.getMessage().contains("non-existent-vn-id"),
                "Error message should include the unknown VN ID, got: " + ex.getMessage());
    }
}

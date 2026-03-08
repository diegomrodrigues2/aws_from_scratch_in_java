package com.mycloud.vpc.control;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.vpc.intent.*;
import com.mycloud.vpc.repository.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link RuleCompiler}.
 *
 * <p>Uses InMemory repositories and VpcService to set up test data.
 * Verifies compilation correctness, incremental recompilation, invariant validation,
 * and version monotonicity.
 *
 * <p>Requirements: 8.1–8.7
 */
class RuleCompilerTest {

    private VpcService vpcService;
    private RuleCompiler ruleCompiler;

    private VirtualNetworkRepository vnRepo;
    private SubnetRepository subnetRepo;
    private AttachmentRepository attachmentRepo;
    private RouteDomainRepository routeDomainRepo;
    private SecurityGroupRepository sgRepo;
    private NetworkAclRepository naclRepo;
    private CompiledStateRepository compiledStateRepo;

    @BeforeEach
    void setUp() {
        vnRepo = new InMemoryVirtualNetworkRepository();
        subnetRepo = new InMemorySubnetRepository();
        attachmentRepo = new InMemoryAttachmentRepository();
        routeDomainRepo = new InMemoryRouteDomainRepository();
        sgRepo = new InMemorySecurityGroupRepository();
        naclRepo = new InMemoryNetworkAclRepository();
        compiledStateRepo = new InMemoryCompiledStateRepository();

        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        vpcService = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                lockManager);

        ruleCompiler = new RuleCompiler(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                compiledStateRepo);
    }

    // -------------------------------------------------------------------------
    // Test 1: compile_singleAttachment_success
    // -------------------------------------------------------------------------

    @Test
    void compile_singleAttachment_success() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.0.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        Attachment attachment = vpcService.createAttachment(subnet.subnetId(), null, true);

        CompiledAttachmentState state = ruleCompiler.compile(attachment);

        // attachmentId matches
        assertEquals(attachment.attachmentId(), state.attachmentId());

        // networkContext VNI matches VN's VNI
        assertEquals(vn.vni(), state.networkContext().vni());

        // routeTable is not null and has the LOCAL route
        assertNotNull(state.routeTable());
        assertNotNull(state.routeTable().sortedRoutes());
        boolean hasLocalRoute = state.routeTable().sortedRoutes().stream()
                .anyMatch(r -> r.nextHop().type() == NextHopType.LOCAL);
        assertTrue(hasLocalRoute, "Route table must contain the LOCAL route");

        // expandedSgRules is not null (default SG has empty rules)
        assertNotNull(state.expandedSgRules());

        // orderedNaclRules contains the default NACL rules (ALLOW ALL)
        assertNotNull(state.orderedNaclRules());
        assertFalse(state.orderedNaclRules().isEmpty(),
                "Default NACL must have at least one rule (ALLOW ALL)");
        boolean hasAllowRule = state.orderedNaclRules().stream()
                .anyMatch(r -> r.action() == RuleAction.ALLOW);
        assertTrue(hasAllowRule, "Default NACL must contain an ALLOW rule");

        // version > 0
        assertTrue(state.version() > 0, "Version must be positive");

        // state is saved in CompiledStateRepository
        assertTrue(compiledStateRepo.findByAttachmentId(attachment.attachmentId()).isPresent(),
                "Compiled state must be persisted in the repository");
    }

    // -------------------------------------------------------------------------
    // Test 2: compile_naclRulesOrderedByRuleNumber
    // -------------------------------------------------------------------------

    @Test
    void compile_naclRulesOrderedByRuleNumber() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.1.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.1.1.0/24", "us-east-1a");

        // Create a custom NACL and add rules out of order: 200, 100, 300
        NetworkAcl customNacl = vpcService.createNetworkAcl(vn.virtualNetworkId());
        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        vpcService.addNetworkAclRule(customNacl.networkAclId(),
                new NetworkAclRule(200, RuleDirection.INGRESS, "tcp", 80, 80, allCidr, RuleAction.ALLOW));
        vpcService.addNetworkAclRule(customNacl.networkAclId(),
                new NetworkAclRule(100, RuleDirection.INGRESS, "tcp", 443, 443, allCidr, RuleAction.ALLOW));
        vpcService.addNetworkAclRule(customNacl.networkAclId(),
                new NetworkAclRule(300, RuleDirection.INGRESS, "-1", 0, 65535, allCidr, RuleAction.DENY));

        // Associate the custom NACL to the subnet
        vpcService.associateSubnetToNetworkAcl(subnet.subnetId(), customNacl.networkAclId());

        Attachment attachment = vpcService.createAttachment(subnet.subnetId(), null, true);
        CompiledAttachmentState state = ruleCompiler.compile(attachment);

        List<NetworkAclRule> naclRules = state.orderedNaclRules();
        assertFalse(naclRules.isEmpty(), "NACL rules must not be empty");

        // Verify ascending order by ruleNumber
        for (int i = 0; i < naclRules.size() - 1; i++) {
            assertTrue(naclRules.get(i).ruleNumber() <= naclRules.get(i + 1).ruleNumber(),
                    "NACL rules must be sorted ascending by ruleNumber, but found "
                    + naclRules.get(i).ruleNumber() + " before " + naclRules.get(i + 1).ruleNumber());
        }

        // Verify the three custom rules appear in order 100, 200, 300
        List<Integer> ruleNumbers = naclRules.stream()
                .map(NetworkAclRule::ruleNumber)
                .toList();
        int idx100 = ruleNumbers.indexOf(100);
        int idx200 = ruleNumbers.indexOf(200);
        int idx300 = ruleNumbers.indexOf(300);
        assertTrue(idx100 >= 0 && idx200 >= 0 && idx300 >= 0, "All three custom rules must be present");
        assertTrue(idx100 < idx200 && idx200 < idx300,
                "Rules must appear in ascending ruleNumber order: 100 < 200 < 300");
    }

    // -------------------------------------------------------------------------
    // Test 3: compile_sgRulesAreUnionOfAllGroups
    // -------------------------------------------------------------------------

    @Test
    void compile_sgRulesAreUnionOfAllGroups() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.2.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.2.1.0/24", "us-east-1a");

        // Create two SecurityGroups, each with one rule
        SecurityGroup sg1 = vpcService.createSecurityGroup(vn.virtualNetworkId(), "sg-1", "First SG");
        SecurityGroup sg2 = vpcService.createSecurityGroup(vn.virtualNetworkId(), "sg-2", "Second SG");

        CidrBlock allCidr = CidrBlock.parse("0.0.0.0/0");
        SecurityGroupRule rule1 = new SecurityGroupRule(
                UUID.randomUUID().toString(), "tcp", 80, 80, allCidr, RuleAction.ALLOW);
        SecurityGroupRule rule2 = new SecurityGroupRule(
                UUID.randomUUID().toString(), "tcp", 443, 443, allCidr, RuleAction.ALLOW);

        vpcService.addSecurityGroupRule(sg1.securityGroupId(), rule1, RuleDirection.INGRESS);
        vpcService.addSecurityGroupRule(sg2.securityGroupId(), rule2, RuleDirection.INGRESS);

        // Create attachment with both SGs
        Attachment attachment = vpcService.createAttachment(
                subnet.subnetId(), List.of(sg1.securityGroupId(), sg2.securityGroupId()), true);

        CompiledAttachmentState state = ruleCompiler.compile(attachment);

        List<SecurityGroupRule> sgRules = state.expandedSgRules();

        // Both rules must be present (union of all SGs)
        boolean hasRule1 = sgRules.stream().anyMatch(r -> r.ruleId().equals(rule1.ruleId()));
        boolean hasRule2 = sgRules.stream().anyMatch(r -> r.ruleId().equals(rule2.ruleId()));
        assertTrue(hasRule1, "expandedSgRules must contain rule from sg1");
        assertTrue(hasRule2, "expandedSgRules must contain rule from sg2");
    }

    // -------------------------------------------------------------------------
    // Test 4: compile_invariant_noSecurityGroup_throwsException
    // -------------------------------------------------------------------------

    @Test
    void compile_invariant_noSecurityGroup_throwsException() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.3.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.3.1.0/24", "us-east-1a");

        // Manually create an Attachment with an empty SG list and save directly to repo
        Attachment attachmentWithNoSg = new Attachment(
                UUID.randomUUID().toString(),
                subnet.subnetId(),
                vn.virtualNetworkId(),
                subnet.availabilityZone(),
                "10.3.1.10",
                "02:aa:bb:cc:dd:ee",
                List.of(),   // empty SG list — violates invariant
                true,
                null,
                System.currentTimeMillis());
        attachmentRepo.save(attachmentWithNoSg);

        IllegalStateException ex = assertThrows(
                IllegalStateException.class,
                () -> ruleCompiler.compile(attachmentWithNoSg));

        assertTrue(ex.getMessage().toLowerCase().contains("security"),
                "Exception message should mention SecurityGroup, got: " + ex.getMessage());
    }

    // -------------------------------------------------------------------------
    // Test 5: recompileForRouteDomain_recompilesAffectedAttachments
    // -------------------------------------------------------------------------

    @Test
    void recompileForRouteDomain_recompilesAffectedAttachments() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.4.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.4.1.0/24", "us-east-1a");
        Attachment att1 = vpcService.createAttachment(subnet.subnetId(), null, true);
        Attachment att2 = vpcService.createAttachment(subnet.subnetId(), null, false);

        // Compile both attachments initially
        CompiledAttachmentState state1Before = ruleCompiler.compile(att1);
        CompiledAttachmentState state2Before = ruleCompiler.compile(att2);

        long version1Before = state1Before.version();
        long version2Before = state2Before.version();

        // Trigger recompilation for the default RouteDomain
        String defaultRdId = vn.defaultRouteDomainId();
        List<CompiledAttachmentState> recompiled = ruleCompiler.recompileForRouteDomain(defaultRdId);

        assertEquals(2, recompiled.size(), "Both attachments must be recompiled");

        // Verify new versions are greater than old versions
        CompiledAttachmentState state1After = compiledStateRepo
                .findByAttachmentId(att1.attachmentId()).orElseThrow();
        CompiledAttachmentState state2After = compiledStateRepo
                .findByAttachmentId(att2.attachmentId()).orElseThrow();

        assertTrue(state1After.version() > version1Before,
                "Version for att1 must increase after recompilation");
        assertTrue(state2After.version() > version2Before,
                "Version for att2 must increase after recompilation");
    }

    // -------------------------------------------------------------------------
    // Test 6: recompileForSecurityGroup_recompilesAffectedAttachments
    // -------------------------------------------------------------------------

    @Test
    void recompileForSecurityGroup_recompilesAffectedAttachments() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.5.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.5.1.0/24", "us-east-1a");

        // Create attachment with default SG
        Attachment attachment = vpcService.createAttachment(subnet.subnetId(), null, true);
        CompiledAttachmentState stateBefore = ruleCompiler.compile(attachment);
        long versionBefore = stateBefore.version();

        // Trigger recompilation for the default SG
        String defaultSgId = vn.defaultSecurityGroupId();
        List<CompiledAttachmentState> recompiled = ruleCompiler.recompileForSecurityGroup(defaultSgId);

        assertFalse(recompiled.isEmpty(), "At least one attachment must be recompiled");

        CompiledAttachmentState stateAfter = compiledStateRepo
                .findByAttachmentId(attachment.attachmentId()).orElseThrow();

        assertTrue(stateAfter.version() > versionBefore,
                "Version must increase after recompilation triggered by SG change");
    }

    // -------------------------------------------------------------------------
    // Test 7: recompileForNetworkAcl_recompilesAffectedAttachments
    // -------------------------------------------------------------------------

    @Test
    void recompileForNetworkAcl_recompilesAffectedAttachments() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.6.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.6.1.0/24", "us-east-1a");
        Attachment attachment = vpcService.createAttachment(subnet.subnetId(), null, true);

        CompiledAttachmentState stateBefore = ruleCompiler.compile(attachment);
        long versionBefore = stateBefore.version();

        // Trigger recompilation for the default NACL
        String defaultNaclId = vn.defaultNetworkAclId();
        List<CompiledAttachmentState> recompiled = ruleCompiler.recompileForNetworkAcl(defaultNaclId);

        assertFalse(recompiled.isEmpty(), "At least one attachment must be recompiled");

        CompiledAttachmentState stateAfter = compiledStateRepo
                .findByAttachmentId(attachment.attachmentId()).orElseThrow();

        assertTrue(stateAfter.version() > versionBefore,
                "Version must increase after recompilation triggered by NACL change");
    }

    // -------------------------------------------------------------------------
    // Test 8: compile_versionIsMonotonicallyIncreasing
    // -------------------------------------------------------------------------

    @Test
    void compile_versionIsMonotonicallyIncreasing() {
        VirtualNetwork vn = vpcService.createVirtualNetwork("acct-1", "10.7.0.0/16", "us-east-1");
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.7.1.0/24", "us-east-1a");
        Attachment attachment = vpcService.createAttachment(subnet.subnetId(), null, true);

        CompiledAttachmentState firstCompile = ruleCompiler.compile(attachment);
        CompiledAttachmentState secondCompile = ruleCompiler.compile(attachment);

        assertTrue(secondCompile.version() > firstCompile.version(),
                "Second compilation version (" + secondCompile.version()
                + ") must be greater than first (" + firstCompile.version() + ")");
    }
}

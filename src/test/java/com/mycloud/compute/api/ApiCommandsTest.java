package com.mycloud.compute.api;

import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.IdempotencyStore;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.agent.ObservedInstanceState;
import com.mycloud.compute.instance.*;
import com.mycloud.compute.lifecycle.InstanceState;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.metadata.MetadataProfile;
import com.mycloud.compute.network.ENI;
import com.mycloud.compute.repository.*;
import com.mycloud.compute.storage.*;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryNetworkAclRepository;
import com.mycloud.vpc.repository.InMemoryRouteDomainRepository;
import com.mycloud.vpc.repository.InMemorySecurityGroupRepository;
import com.mycloud.vpc.repository.InMemorySubnetRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;
import com.mycloud.vpc.repository.SubnetRepository;
import com.mycloud.core.identity.Principal;
import com.mycloud.core.policy.Effect;
import com.mycloud.core.policy.Policy;
import com.mycloud.core.policy.PolicyStatement;
import com.mycloud.core.repository.InMemoryPolicyRepository;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for API Commands (Command Pattern).
 * Requirements: 11.3, 11.4, 11.5, 11.6, 11.7, 11.8, 11.10
 */
class ApiCommandsTest {

    private static final String ACCOUNT_ID = "acc-001";
    private static final String REGION = "us-east-1";
    private static final String AZ = "us-east-1a";
    private static final String VPC_ID = "vpc-001";
    private static final String SUBNET_ID = "subnet-001";

    private InMemoryInstanceRepository instanceRepository;
    private InstanceStateMachine stateMachine;
    private StorageService storageService;
    private AdmissionService admissionService;
    private Principal principal;

    @BeforeEach
    void setUp() {
        instanceRepository = new InMemoryInstanceRepository();
        LifecycleEventRepository lifecycleRepo = new InMemoryLifecycleEventRepository();
        stateMachine = new InstanceStateMachine(lifecycleRepo);

        VolumeRepository volumeRepository = new InMemoryVolumeRepository();
        ImageRepository imageRepository = new InMemoryImageRepository();
        storageService = new StorageService(volumeRepository, imageRepository);

        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        IdempotencyStore idempotencyStore = new IdempotencyStore(lockManager);
        LaunchRequestRepository launchRequestRepository = new InMemoryLaunchRequestRepository();
        InstanceTypeRepository instanceTypeRepository = new InMemoryInstanceTypeRepository();
        SubnetRepository subnetRepository = new InMemorySubnetRepository();

        instanceTypeRepository.save(new InstanceType("t3.micro", 2, 1024, "x86_64", "general"));
        imageRepository.save(new Image("ami-001", "linux", "Linux AMI", "x86_64", 8, "owner-1",
                System.currentTimeMillis()));

        // Create VPC and subnet via VpcService
        VpcService vpcService = new VpcService(
                new InMemoryVirtualNetworkRepository(),
                subnetRepository,
                new InMemoryAttachmentRepository(),
                new InMemoryRouteDomainRepository(),
                new InMemorySecurityGroupRepository(),
                new InMemoryNetworkAclRepository(),
                lockManager);
        com.mycloud.vpc.intent.VirtualNetwork vn = vpcService.createVirtualNetwork(
                ACCOUNT_ID, "10.0.0.0/16", REGION);
        // Seed a subnet with the fixed SUBNET_ID used in tests
        subnetRepository.save(new com.mycloud.vpc.intent.Subnet(
                SUBNET_ID, vn.virtualNetworkId(),
                com.mycloud.vpc.intent.CidrBlock.parse("10.0.0.0/24"),
                AZ, vn.defaultRouteDomainId(), vn.defaultNetworkAclId(),
                System.currentTimeMillis()));

        PolicyEnforcementPoint pep = buildAllowAllPep();
        admissionService = new AdmissionService(
                idempotencyStore, launchRequestRepository, instanceTypeRepository,
                imageRepository, subnetRepository, pep);

        principal = testPrincipal();
    }

    // ── RunInstancesCommand ───────────────────────────────────────────────────

    @Test
    void runInstances_validRequest_returnsInstanceIds() throws Exception {
        // Requirement 11.3
        LaunchRequest request = validLaunchRequest("token-run-1");
        RunInstancesCommand cmd = new RunInstancesCommand(request, admissionService, principal);

        List<String> instanceIds = cmd.execute();

        assertNotNull(instanceIds);
        assertFalse(instanceIds.isEmpty());
        assertEquals(1, instanceIds.size());
    }

    @Test
    void runInstances_instanceIdsHaveCorrectPrefix() throws Exception {
        // Requirement 11.3
        LaunchRequest request = validLaunchRequest("token-run-2");
        RunInstancesCommand cmd = new RunInstancesCommand(request, admissionService, principal);

        List<String> instanceIds = cmd.execute();

        for (String id : instanceIds) {
            assertTrue(id.startsWith("i-"), "Instance ID should start with 'i-', got: " + id);
        }
    }

    @Test
    void runInstances_actionNameIsCorrect() {
        LaunchRequest request = validLaunchRequest("token-run-3");
        RunInstancesCommand cmd = new RunInstancesCommand(request, admissionService, principal);

        assertEquals("RunInstances", cmd.actionName());
    }

    @Test
    void runInstances_contextContainsPrincipal() {
        LaunchRequest request = validLaunchRequest("token-run-4");
        RunInstancesCommand cmd = new RunInstancesCommand(request, admissionService, principal);

        assertSame(principal, cmd.getContext().principal());
    }

    @Test
    void runInstances_duplicateClientToken_returnsSameIds() throws Exception {
        // Idempotency: same token returns same result
        LaunchRequest request = validLaunchRequest("token-idem-1");
        RunInstancesCommand cmd1 = new RunInstancesCommand(request, admissionService, principal);
        RunInstancesCommand cmd2 = new RunInstancesCommand(request, admissionService, principal);

        List<String> ids1 = cmd1.execute();
        List<String> ids2 = cmd2.execute();

        assertEquals(ids1, ids2);
    }

    // ── StopInstancesCommand ──────────────────────────────────────────────────

    @Test
    void stopInstances_runningInstance_transitionsToStopped() {
        // Requirement 11.4
        InstanceAggregate instance = buildInstance("i-stop001", InstanceState.RUNNING);
        instanceRepository.save(instance);

        StopInstancesCommand cmd = new StopInstancesCommand(
                List.of("i-stop001"), instanceRepository, stateMachine, principal);
        List<String> stopped = cmd.execute();

        assertEquals(List.of("i-stop001"), stopped);
        assertEquals(InstanceState.STOPPED, instanceRepository.findById(InstanceId.of("i-stop001"))
                .orElseThrow().getState());
    }

    @Test
    void stopInstances_actionNameIsCorrect() {
        StopInstancesCommand cmd = new StopInstancesCommand(
                List.of(), instanceRepository, stateMachine, principal);
        assertEquals("StopInstances", cmd.actionName());
    }

    @Test
    void stopInstances_instanceNotRunning_throwsIllegalStateException() {
        // Requirement 11.10
        InstanceAggregate instance = buildInstance("i-stop002", InstanceState.STOPPED);
        instanceRepository.save(instance);

        StopInstancesCommand cmd = new StopInstancesCommand(
                List.of("i-stop002"), instanceRepository, stateMachine, principal);

        IllegalStateException ex = assertThrows(IllegalStateException.class, cmd::execute);
        assertTrue(ex.getMessage().contains("i-stop002"));
        assertTrue(ex.getMessage().contains("STOPPED"));
    }

    @Test
    void stopInstances_instanceNotFound_throwsIllegalArgumentException() {
        StopInstancesCommand cmd = new StopInstancesCommand(
                List.of("i-nonexistent"), instanceRepository, stateMachine, principal);

        assertThrows(IllegalArgumentException.class, cmd::execute);
    }

    // ── StartInstancesCommand ─────────────────────────────────────────────────

    @Test
    void startInstances_stoppedInstance_transitionsToPending() {
        // Requirement 11.5
        InstanceAggregate instance = buildInstance("i-start001", InstanceState.STOPPED);
        instanceRepository.save(instance);

        StartInstancesCommand cmd = new StartInstancesCommand(
                List.of("i-start001"), instanceRepository, stateMachine, principal);
        List<String> started = cmd.execute();

        assertEquals(List.of("i-start001"), started);
        assertEquals(InstanceState.PENDING, instanceRepository.findById(InstanceId.of("i-start001"))
                .orElseThrow().getState());
    }

    @Test
    void startInstances_instanceNotStopped_throwsIllegalStateException() {
        // Requirement 11.10
        InstanceAggregate instance = buildInstance("i-start002", InstanceState.RUNNING);
        instanceRepository.save(instance);

        StartInstancesCommand cmd = new StartInstancesCommand(
                List.of("i-start002"), instanceRepository, stateMachine, principal);

        IllegalStateException ex = assertThrows(IllegalStateException.class, cmd::execute);
        assertTrue(ex.getMessage().contains("i-start002"));
        assertTrue(ex.getMessage().contains("RUNNING"));
    }

    // ── RebootInstancesCommand ────────────────────────────────────────────────

    @Test
    void rebootInstances_runningInstance_endsInRunning() {
        InstanceAggregate instance = buildInstance("i-reboot001", InstanceState.RUNNING);
        instanceRepository.save(instance);

        RebootInstancesCommand cmd = new RebootInstancesCommand(
                List.of("i-reboot001"), instanceRepository, stateMachine, principal);
        List<String> rebooted = cmd.execute();

        assertEquals(List.of("i-reboot001"), rebooted);
        assertEquals(InstanceState.RUNNING, instanceRepository.findById(InstanceId.of("i-reboot001"))
                .orElseThrow().getState());
    }

    @Test
    void rebootInstances_instanceNotRunning_throwsIllegalStateException() {
        // Requirement 11.10
        InstanceAggregate instance = buildInstance("i-reboot002", InstanceState.STOPPED);
        instanceRepository.save(instance);

        RebootInstancesCommand cmd = new RebootInstancesCommand(
                List.of("i-reboot002"), instanceRepository, stateMachine, principal);

        assertThrows(IllegalStateException.class, cmd::execute);
    }

    // ── TerminateInstancesCommand ─────────────────────────────────────────────

    @Test
    void terminateInstances_runningInstance_transitionsToTerminated() {
        // Requirement 11.6
        InstanceAggregate instance = buildInstance("i-term001", InstanceState.RUNNING);
        instanceRepository.save(instance);

        TerminateInstancesCommand cmd = new TerminateInstancesCommand(
                List.of("i-term001"), instanceRepository, stateMachine, storageService, principal);
        List<String> terminated = cmd.execute();

        assertEquals(List.of("i-term001"), terminated);
        assertEquals(InstanceState.TERMINATED, instanceRepository.findById(InstanceId.of("i-term001"))
                .orElseThrow().getState());
    }

    @Test
    void terminateInstances_stoppedInstance_transitionsToTerminated() {
        // Requirement 11.6 — can terminate from STOPPED too
        InstanceAggregate instance = buildInstance("i-term002", InstanceState.STOPPED);
        instanceRepository.save(instance);

        TerminateInstancesCommand cmd = new TerminateInstancesCommand(
                List.of("i-term002"), instanceRepository, stateMachine, storageService, principal);
        cmd.execute();

        assertEquals(InstanceState.TERMINATED, instanceRepository.findById(InstanceId.of("i-term002"))
                .orElseThrow().getState());
    }

    @Test
    void terminateInstances_alreadyTerminated_throwsIllegalStateException() {
        // Requirement 11.10
        InstanceAggregate instance = buildInstance("i-term003", InstanceState.RUNNING);
        instanceRepository.save(instance);
        stateMachine.transition(instance, InstanceState.SHUTTING_DOWN, "test");
        stateMachine.transition(instance, InstanceState.TERMINATED, "test");
        instanceRepository.save(instance);

        TerminateInstancesCommand cmd = new TerminateInstancesCommand(
                List.of("i-term003"), instanceRepository, stateMachine, storageService, principal);

        IllegalStateException ex = assertThrows(IllegalStateException.class, cmd::execute);
        assertTrue(ex.getMessage().contains("TERMINATED"));
    }

    @Test
    void terminateInstances_actionNameIsCorrect() {
        TerminateInstancesCommand cmd = new TerminateInstancesCommand(
                List.of(), instanceRepository, stateMachine, storageService, principal);
        assertEquals("TerminateInstances", cmd.actionName());
    }

    // ── DescribeInstancesCommand ──────────────────────────────────────────────

    @Test
    void describeInstances_byInstanceId_returnsMatchingInstance() {
        // Requirement 11.7
        InstanceAggregate instance = buildInstance("i-desc001", InstanceState.RUNNING);
        instanceRepository.save(instance);

        DescribeInstancesCommand cmd = new DescribeInstancesCommand(
                List.of("i-desc001"), null, null, null, instanceRepository, principal);
        List<InstanceSummary> results = cmd.execute();

        assertEquals(1, results.size());
        assertEquals("i-desc001", results.get(0).instanceId());
    }

    @Test
    void describeInstances_byState_returnsOnlyMatchingInstances() {
        // Requirement 11.7
        InstanceAggregate running = buildInstance("i-desc002", InstanceState.RUNNING);
        InstanceAggregate stopped = buildInstance("i-desc003", InstanceState.STOPPED);
        instanceRepository.save(running);
        instanceRepository.save(stopped);

        DescribeInstancesCommand cmd = new DescribeInstancesCommand(
                null, null, Set.of(InstanceState.RUNNING), null, instanceRepository, principal);
        List<InstanceSummary> results = cmd.execute();

        assertTrue(results.stream().anyMatch(s -> "i-desc002".equals(s.instanceId())));
        assertTrue(results.stream().noneMatch(s -> "i-desc003".equals(s.instanceId())));
    }

    @Test
    void describeInstances_byTags_returnsOnlyTaggedInstances() {
        // Requirement 11.7
        InstanceAggregate tagged = buildInstanceWithTags("i-desc004", InstanceState.RUNNING,
                Map.of("env", "prod"));
        InstanceAggregate untagged = buildInstance("i-desc005", InstanceState.RUNNING);
        instanceRepository.save(tagged);
        instanceRepository.save(untagged);

        DescribeInstancesCommand cmd = new DescribeInstancesCommand(
                null, Map.of("env", "prod"), null, null, instanceRepository, principal);
        List<InstanceSummary> results = cmd.execute();

        assertTrue(results.stream().anyMatch(s -> "i-desc004".equals(s.instanceId())));
        assertTrue(results.stream().noneMatch(s -> "i-desc005".equals(s.instanceId())));
    }

    @Test
    void describeInstances_byVpcId_returnsOnlyInstancesInVpc() {
        // Requirement 11.7
        InstanceAggregate inVpc = buildInstance("i-desc006", InstanceState.RUNNING);
        instanceRepository.save(inVpc);

        DescribeInstancesCommand cmd = new DescribeInstancesCommand(
                null, null, null, VPC_ID, instanceRepository, principal);
        List<InstanceSummary> results = cmd.execute();

        assertTrue(results.stream().anyMatch(s -> "i-desc006".equals(s.instanceId())));
    }

    @Test
    void describeInstances_nonExistentId_returnsEmptyList() {
        DescribeInstancesCommand cmd = new DescribeInstancesCommand(
                List.of("i-nonexistent"), null, null, null, instanceRepository, principal);
        List<InstanceSummary> results = cmd.execute();

        assertTrue(results.isEmpty());
    }

    @Test
    void describeInstances_actionNameIsCorrect() {
        DescribeInstancesCommand cmd = new DescribeInstancesCommand(
                null, null, null, null, instanceRepository, principal);
        assertEquals("DescribeInstances", cmd.actionName());
    }

    // ── DescribeInstanceStatusCommand ─────────────────────────────────────────

    @Test
    void describeInstanceStatus_withObservedState_returnsHealthyStatus() {
        // Requirement 11.8
        InstanceAggregate instance = buildInstance("i-status001", InstanceState.RUNNING);
        instanceRepository.save(instance);

        ObservedInstanceState observed = new ObservedInstanceState(
                "i-status001", InstanceState.RUNNING, "HEALTHY",
                1L, Map.of(), null, false, System.currentTimeMillis());

        DescribeInstanceStatusCommand cmd = new DescribeInstanceStatusCommand(
                List.of("i-status001"), Map.of("i-status001", observed),
                instanceRepository, principal);
        List<InstanceStatus> results = cmd.execute();

        assertEquals(1, results.size());
        assertEquals("i-status001", results.get(0).instanceId());
        assertEquals("HEALTHY", results.get(0).health());
        assertEquals(InstanceState.RUNNING, results.get(0).state());
    }

    @Test
    void describeInstanceStatus_noObservedState_returnsUnknownHealth() {
        // Requirement 11.8
        InstanceAggregate instance = buildInstance("i-status002", InstanceState.RUNNING);
        instanceRepository.save(instance);

        DescribeInstanceStatusCommand cmd = new DescribeInstanceStatusCommand(
                List.of("i-status002"), Map.of(), instanceRepository, principal);
        List<InstanceStatus> results = cmd.execute();

        assertEquals(1, results.size());
        assertEquals("UNKNOWN", results.get(0).health());
    }

    @Test
    void describeInstanceStatus_actionNameIsCorrect() {
        DescribeInstanceStatusCommand cmd = new DescribeInstanceStatusCommand(
                null, null, instanceRepository, principal);
        assertEquals("DescribeInstanceStatus", cmd.actionName());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private InstanceAggregate buildInstance(String instanceId, InstanceState initialState) {
        return buildInstanceWithTags(instanceId, initialState, Map.of());
    }

    private InstanceAggregate buildInstanceWithTags(String instanceId, InstanceState initialState,
                                                     Map<String, String> tags) {
        InstanceType type = new InstanceType("t3.micro", 2, 1024, "x86_64", "general");
        ENI eni = new ENI("eni-" + instanceId, instanceId, SUBNET_ID, VPC_ID, AZ,
                "10.0.0.2", null, "02:00:00:00:00:01", List.of(), true, System.currentTimeMillis());
        Volume vol = new Volume("vol-" + instanceId, ACCOUNT_ID, AZ, 8, "gp2",
                instanceId, "/dev/sda1", VolumeState.IN_USE, null, System.currentTimeMillis());
        BlockDeviceMapping bdm = new BlockDeviceMapping("/dev/sda1", "vol-" + instanceId,
                null, 8, "gp2", true);
        MetadataProfile mp = new MetadataProfile(instanceId, "t3.micro", AZ, REGION,
                "10.0.0.2", null, "02:00:00:00:00:01", List.of("sg-1"), null, null, 1);
        Image image = new Image("ami-001", "linux", "Linux AMI", "x86_64", 8, "owner-1",
                System.currentTimeMillis());

        InstanceAggregate instance = new InstanceAggregateBuilder()
                .instanceId(InstanceId.of(instanceId))
                .accountId(ACCOUNT_ID)
                .region(REGION)
                .availabilityZone(AZ)
                .compute(new ComputeComponent(type, 2, 1024, "mock"))
                .network(new NetworkComponent(List.of(eni)))
                .storage(new StorageComponent(List.of(bdm), List.of(vol)))
                .context(new ContextComponent(mp, true))
                .instanceType(type)
                .image(image)
                .tags(tags)
                .build();

        if (initialState != InstanceState.PENDING) {
            instance.setState(initialState);
        }
        return instance;
    }

    private LaunchRequest validLaunchRequest(String clientToken) {
        return new LaunchRequest(
                "req-" + clientToken,
                ACCOUNT_ID,
                REGION,
                clientToken,
                "t3.micro",
                "ami-001",
                SUBNET_ID,
                List.of(),
                List.of(),
                null,
                1,
                1,
                null,
                null,
                Map.of(),
                System.currentTimeMillis(),
                "hash-" + clientToken);
    }

    private Principal testPrincipal() {
        return new Principal() {
            @Override public String getId() { return "user-1"; }
            @Override public String getAccountId() { return ACCOUNT_ID; }
            @Override public String getOrgId() { return "mycloud"; }
            @Override public Set<String> getRoles() { return Set.of("admin"); }
        };
    }

    private PolicyEnforcementPoint buildAllowAllPep() {
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        PolicyStatement statement = new PolicyStatement(
                Effect.ALLOW, Set.of("compute:*"), Set.of("*"), null);
        Policy policy = new Policy("policy-allow", "allow-all", List.of(statement));
        policyRepo.save(policy);
        policyRepo.attachToRole(policy.getId(), "admin");
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(policyRepo);
        return new PolicyEnforcementPoint(pdp);
    }
}

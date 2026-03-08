package com.mycloud.compute.orchestration;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.RoundRobinStrategy;
import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.IdempotencyStore;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.instance.InstanceType;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.metadata.MetadataService;
import com.mycloud.compute.placement.HostCandidate;
import com.mycloud.compute.placement.InsufficientCapacityException;
import com.mycloud.compute.placement.PlacementService;
import com.mycloud.compute.placement.SpreadStrategy;
import com.mycloud.compute.repository.InMemoryHostRepository;
import com.mycloud.compute.repository.InMemoryImageRepository;
import com.mycloud.compute.repository.InMemoryInstanceRepository;
import com.mycloud.compute.repository.InMemoryInstanceTypeRepository;
import com.mycloud.compute.repository.InMemoryLaunchRequestRepository;
import com.mycloud.compute.repository.InMemoryLifecycleEventRepository;
import com.mycloud.compute.repository.InMemoryVolumeRepository;
import com.mycloud.compute.repository.InstanceRepository;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.StorageService;
import com.mycloud.compute.vmm.MockVMMProviderFactory;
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
import com.mycloud.vpc.integration.NetworkProvider;
import com.mycloud.vpc.integration.VpcNetworkProvider;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryNetworkAclRepository;
import com.mycloud.vpc.repository.InMemoryRouteDomainRepository;
import com.mycloud.vpc.repository.InMemorySecurityGroupRepository;
import com.mycloud.vpc.repository.InMemorySubnetRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link Orchestrator}.
 * Requirements: 13.1, 13.8, 13.9, 13.10
 */
class OrchestratorTest {

    private static final String ACCOUNT_ID = "acc-test";
    private static final String REGION = "us-east-1";
    private static final String AZ = "us-east-1a";
    private static final String HOST_ID = "host-1";
    private static final String IMAGE_ID = "ami-test";
    private static final String INSTANCE_TYPE_ID = "t3.micro";

    private Orchestrator orchestrator;
    private HostAgent hostAgent;
    private InstanceRepository instanceRepository;

    // VPC module repositories (shared so we can seed subnet data)
    private com.mycloud.vpc.repository.SubnetRepository subnetRepo;
    private VpcService vpcService;
    private String subnetId;

    @BeforeEach
    void setUp() {
        // Compute repositories
        InMemoryInstanceTypeRepository instanceTypeRepo = new InMemoryInstanceTypeRepository();
        InMemoryImageRepository imageRepo = new InMemoryImageRepository();
        InMemoryVolumeRepository volumeRepo = new InMemoryVolumeRepository();
        InMemoryHostRepository hostRepo = new InMemoryHostRepository();
        InMemoryInstanceRepository instanceRepo = new InMemoryInstanceRepository();
        this.instanceRepository = instanceRepo;

        // VPC module repositories
        InMemoryVirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        subnetRepo = new InMemorySubnetRepository();
        InMemoryAttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        InMemoryRouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        InMemorySecurityGroupRepository sgRepo = new InMemorySecurityGroupRepository();
        InMemoryNetworkAclRepository naclRepo = new InMemoryNetworkAclRepository();

        LockManager lockManager = new LockManager(new InMemoryLockRepository());

        // VpcService and NetworkProvider
        vpcService = new VpcService(vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo, lockManager);
        NetworkProvider networkProvider = new VpcNetworkProvider(vpcService, attachmentRepo);

        // Seed test data
        instanceTypeRepo.save(new InstanceType(INSTANCE_TYPE_ID, 2, 1024, "x86_64", "general"));
        imageRepo.save(new Image(IMAGE_ID, "test-linux", "Test Linux AMI", "x86_64", 8, "owner-1",
                System.currentTimeMillis()));

        // Create VPC and subnet via VpcService
        com.mycloud.vpc.intent.VirtualNetwork vn = vpcService.createVirtualNetwork(
                ACCOUNT_ID, "10.0.0.0/16", REGION);
        com.mycloud.vpc.intent.Subnet subnet = vpcService.createSubnet(
                vn.virtualNetworkId(), "10.0.1.0/24", AZ);
        this.subnetId = subnet.subnetId();

        hostRepo.save(new HostCandidate(HOST_ID, AZ, 16, 65536L, 16, 65536L,
                Map.of("hardwareProfile", "general")));

        // Services
        IdempotencyStore idempotencyStore = new IdempotencyStore(lockManager);
        InMemoryLaunchRequestRepository launchRequestRepo = new InMemoryLaunchRequestRepository();
        PolicyEnforcementPoint pep = buildAllowAllPep();

        AdmissionService admissionService = new AdmissionService(
                idempotencyStore, launchRequestRepo, instanceTypeRepo, imageRepo, subnetRepo, pep);

        PlacementService placementService = new PlacementService(
                hostRepo, lockManager, new SpreadStrategy(), 60_000L);

        StorageService storageService = new StorageService(volumeRepo, imageRepo);
        MetadataService metadataService = new MetadataService();
        InstanceStateMachine stateMachine = new InstanceStateMachine(
                new InMemoryLifecycleEventRepository());

        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        LoadBalancer loadBalancer = new LoadBalancer(serviceRegistry, new RoundRobinStrategy());

        hostAgent = new HostAgent(HOST_ID, new MockVMMProviderFactory(), serviceRegistry);
        hostAgent.start("localhost", 9090, Map.of("az", AZ, "vcpus_total", "16",
                "memory_total_mb", "65536", "hardwareProfile", "general"));

        orchestrator = new Orchestrator(
                admissionService, placementService, networkProvider, storageService,
                metadataService, stateMachine, instanceRepo, imageRepo, subnetRepo,
                instanceTypeRepo, loadBalancer, 3, 3_000L);

        orchestrator.registerHostAgent(HOST_ID, hostAgent);
    }

    // ── Happy path ────────────────────────────────────────────────────────────

    @Test
    void orchestrate_happyPath_returnsRunningState() throws Exception {
        OrchestratorResult result = orchestrator.orchestrate(validRequest("token-happy"), testPrincipal());

        assertEquals(WorkflowState.RUNNING, result.finalState());
        assertFalse(result.instanceIds().isEmpty());
        assertEquals(1, result.instanceIds().size());
    }

    @Test
    void orchestrate_happyPath_instanceIdsHaveCorrectPrefix() throws Exception {
        OrchestratorResult result = orchestrator.orchestrate(validRequest("token-prefix"), testPrincipal());

        for (String id : result.instanceIds()) {
            assertTrue(id.startsWith("i-"), "Expected instance ID to start with 'i-', got: " + id);
        }
    }

    @Test
    void orchestrate_happyPath_instancePersistedInRepository() throws Exception {
        OrchestratorResult result = orchestrator.orchestrate(validRequest("token-persist"), testPrincipal());

        String instanceId = result.instanceIds().get(0);
        assertTrue(instanceRepository.findById(
                com.mycloud.compute.instance.InstanceId.of(instanceId)).isPresent(),
                "Instance should be persisted in repository");
    }

    // ── Workflow event audit trail ─────────────────────────────────────────────

    @Test
    void orchestrate_happyPath_recordsWorkflowEvents() throws Exception {
        OrchestratorResult result = orchestrator.orchestrate(validRequest("token-events"), testPrincipal());

        String instanceId = result.instanceIds().get(0);
        List<WorkflowEvent> events = orchestrator.getWorkflowEvents(instanceId);

        assertFalse(events.isEmpty(), "Workflow events should be recorded");
        assertTrue(events.stream().anyMatch(e -> e.newState() == WorkflowState.SCHEDULED));
        assertTrue(events.stream().anyMatch(e -> e.newState() == WorkflowState.ALLOCATED));
        assertTrue(events.stream().anyMatch(e -> e.newState() == WorkflowState.PROVISIONING));
        assertTrue(events.stream().anyMatch(e -> e.newState() == WorkflowState.BOOTING));
    }

    @Test
    void orchestrate_happyPath_recordsGlobalWorkflowEvents() throws Exception {
        orchestrator.orchestrate(validRequest("token-global-events"), testPrincipal());

        List<WorkflowEvent> globalEvents = orchestrator.getWorkflowEvents(null);
        assertFalse(globalEvents.isEmpty());
        assertTrue(globalEvents.stream().anyMatch(e -> e.newState() == WorkflowState.ACCEPTED));
        assertTrue(globalEvents.stream().anyMatch(e -> e.newState() == WorkflowState.ADMITTED));
        assertTrue(globalEvents.stream().anyMatch(e -> e.newState() == WorkflowState.RESOLVED));
    }

    // ── Rollback on placement failure ─────────────────────────────────────────

    @Test
    void orchestrate_placementFailure_throwsOrchestratorException() {
        LaunchRequest request = requestWithAZ("token-no-capacity", "us-west-2a");

        OrchestratorException ex = assertThrows(OrchestratorException.class,
                () -> orchestrator.orchestrate(request, testPrincipal()));

        assertNotNull(ex);
        assertTrue(ex.getCause() instanceof InsufficientCapacityException
                || ex.getMessage().contains("capacity") || ex.getMessage().contains("Placement"));
    }

    @Test
    void orchestrate_placementFailure_recordsRollbackEvents() {
        LaunchRequest request = requestWithAZ("token-rollback-events", "us-west-2a");

        try {
            orchestrator.orchestrate(request, testPrincipal());
        } catch (OrchestratorException ignored) {}

        List<WorkflowEvent> globalEvents = orchestrator.getWorkflowEvents(null);
        assertTrue(globalEvents.stream().anyMatch(e -> e.newState() == WorkflowState.FAILED));
    }

    // ── Rollback on network allocation failure ────────────────────────────────

    @Test
    void orchestrate_networkFailure_throwsOrchestratorException() {
        LaunchRequest request = requestWithSubnet("token-net-fail", "subnet-nonexistent");

        OrchestratorException ex = assertThrows(OrchestratorException.class,
                () -> orchestrator.orchestrate(request, testPrincipal()));

        assertNotNull(ex);
    }

    // ── Idempotency ───────────────────────────────────────────────────────────

    @Test
    void orchestrate_sameClientToken_returnsSameInstanceIds() throws Exception {
        LaunchRequest request = validRequest("token-idempotent");

        OrchestratorResult first = orchestrator.orchestrate(request, testPrincipal());
        OrchestratorResult second = orchestrator.orchestrate(request, testPrincipal());

        assertEquals(first.instanceIds(), second.instanceIds());
    }

    // ── Workflow state transitions ─────────────────────────────────────────────

    @Test
    void orchestrate_happyPath_workflowEventsInCorrectOrder() throws Exception {
        OrchestratorResult result = orchestrator.orchestrate(validRequest("token-order"), testPrincipal());

        List<WorkflowEvent> allEvents = orchestrator.getWorkflowEvents(null);
        allEvents = new java.util.ArrayList<>(allEvents);
        allEvents.addAll(orchestrator.getWorkflowEvents(result.instanceIds().get(0)));

        long acceptedTime = allEvents.stream()
                .filter(e -> e.newState() == WorkflowState.ACCEPTED)
                .mapToLong(WorkflowEvent::timestamp).min().orElse(Long.MAX_VALUE);
        long admittedTime = allEvents.stream()
                .filter(e -> e.newState() == WorkflowState.ADMITTED)
                .mapToLong(WorkflowEvent::timestamp).min().orElse(Long.MAX_VALUE);

        assertTrue(acceptedTime <= admittedTime);
    }

    @Test
    void orchestrate_happyPath_workflowEventsHaveRequiredFields() throws Exception {
        OrchestratorResult result = orchestrator.orchestrate(validRequest("token-fields"), testPrincipal());

        List<WorkflowEvent> events = orchestrator.getWorkflowEvents(result.instanceIds().get(0));
        for (WorkflowEvent event : events) {
            assertNotNull(event.eventId());
            assertTrue(event.timestamp() > 0);
            assertNotNull(event.newState());
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private LaunchRequest validRequest(String clientToken) {
        return new LaunchRequest(
                "req-" + UUID.randomUUID(), ACCOUNT_ID, REGION, clientToken,
                INSTANCE_TYPE_ID, IMAGE_ID, subnetId,
                List.of(), List.of(), null, 1, 1, null, AZ,
                Map.of(), System.currentTimeMillis(), "hash-" + clientToken);
    }

    private LaunchRequest requestWithAZ(String clientToken, String az) {
        return new LaunchRequest(
                "req-" + UUID.randomUUID(), ACCOUNT_ID, REGION, clientToken,
                INSTANCE_TYPE_ID, IMAGE_ID, subnetId,
                List.of(), List.of(), null, 1, 1, null, az,
                Map.of(), System.currentTimeMillis(), "hash-" + clientToken);
    }

    private LaunchRequest requestWithSubnet(String clientToken, String subnet) {
        return new LaunchRequest(
                "req-" + UUID.randomUUID(), ACCOUNT_ID, REGION, clientToken,
                INSTANCE_TYPE_ID, IMAGE_ID, subnet,
                List.of(), List.of(), null, 1, 1, null, AZ,
                Map.of(), System.currentTimeMillis(), "hash-" + clientToken);
    }

    private Principal testPrincipal() {
        return new Principal() {
            @Override public String getId() { return "user-test"; }
            @Override public String getAccountId() { return ACCOUNT_ID; }
            @Override public String getOrgId() { return "mycloud"; }
            @Override public Set<String> getRoles() { return Set.of("admin"); }
        };
    }

    private PolicyEnforcementPoint buildAllowAllPep() {
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        PolicyStatement statement = new PolicyStatement(
                Effect.ALLOW, Set.of("compute:*"), Set.of("*"), null);
        Policy policy = new Policy("policy-allow-all", "allow-all", List.of(statement));
        policyRepo.save(policy);
        policyRepo.attachToRole(policy.getId(), "admin");
        return new PolicyEnforcementPoint(new PolicyDecisionPoint(policyRepo));
    }
}

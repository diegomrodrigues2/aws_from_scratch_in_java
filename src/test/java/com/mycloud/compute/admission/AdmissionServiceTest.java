package com.mycloud.compute.admission;

import com.mycloud.compute.instance.InstanceType;
import com.mycloud.compute.repository.ImageRepository;
import com.mycloud.compute.repository.InMemoryImageRepository;
import com.mycloud.compute.repository.InMemoryInstanceTypeRepository;
import com.mycloud.compute.repository.InMemoryLaunchRequestRepository;
import com.mycloud.compute.repository.InstanceTypeRepository;
import com.mycloud.compute.repository.LaunchRequestRepository;
import com.mycloud.compute.storage.Image;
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
import com.mycloud.security.iam.AccessDeniedException;
import com.mycloud.security.iam.PolicyDecisionPoint;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link AdmissionService}.
 * Requirements: 1.1, 1.2, 1.3, 1.10
 */
class AdmissionServiceTest {

    private static final String ACCOUNT_ID = "acc-123";
    private static final String REGION = "us-east-1";
    private static final String CLIENT_TOKEN = "token-abc";
    private static final String PAYLOAD_HASH = "hash-xyz";

    private AdmissionService admissionService;
    private LaunchRequestRepository launchRequestRepository;
    private InstanceTypeRepository instanceTypeRepository;
    private ImageRepository imageRepository;
    private SubnetRepository subnetRepository;

    // A PDP that always allows — used for the happy path
    private PolicyEnforcementPoint allowAllPep;
    // A PDP that always denies — used for authorization failure tests
    private PolicyEnforcementPoint denyAllPep;

    @BeforeEach
    void setUp() {
        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        IdempotencyStore idempotencyStore = new IdempotencyStore(lockManager);

        launchRequestRepository = new InMemoryLaunchRequestRepository();
        instanceTypeRepository = new InMemoryInstanceTypeRepository();
        imageRepository = new InMemoryImageRepository();
        subnetRepository = new InMemorySubnetRepository();

        // Seed valid resources
        instanceTypeRepository.save(new InstanceType("t3.micro", 2, 1024, "x86_64", "general"));
        imageRepository.save(new Image("ami-001", "linux", "Linux AMI", "x86_64", 8, "owner-1", System.currentTimeMillis()));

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
        vpcService.createSubnet(vn.virtualNetworkId(), "10.0.0.0/24", "us-east-1a");
        // Override subnetId used in tests to match the created subnet
        // We'll use a fixed subnetId by seeding directly
        subnetRepository.save(new com.mycloud.vpc.intent.Subnet(
                "subnet-001", vn.virtualNetworkId(),
                com.mycloud.vpc.intent.CidrBlock.parse("10.0.1.0/24"),
                "us-east-1a", vn.defaultRouteDomainId(), vn.defaultNetworkAclId(),
                System.currentTimeMillis()));

        allowAllPep = buildPep(Effect.ALLOW);
        denyAllPep = buildPep(Effect.DENY);

        admissionService = new AdmissionService(
                idempotencyStore,
                launchRequestRepository,
                instanceTypeRepository,
                imageRepository,
                subnetRepository,
                allowAllPep);
    }

    // ── Happy path — new ClientToken ─────────────────────────────────────────

    @Test
    void admit_newClientToken_returnsAdmissionResultWithInstanceIds()
            throws Exception {
        LaunchRequest request = validRequest(CLIENT_TOKEN, PAYLOAD_HASH);
        Principal principal = testPrincipal();

        AdmissionResult result = admissionService.admit(request, principal);

        assertNotNull(result);
        assertFalse(result.fromCache());
        assertFalse(result.instanceIds().isEmpty());
        assertEquals(request.minCount(), result.instanceIds().size());
    }

    @Test
    void admit_newClientToken_persistsLaunchRequest() throws Exception {
        LaunchRequest request = validRequest(CLIENT_TOKEN, PAYLOAD_HASH);

        admissionService.admit(request, testPrincipal());

        assertTrue(launchRequestRepository.findById(request.requestId()).isPresent());
    }

    @Test
    void admit_newClientToken_instanceIdsHaveCorrectPrefix() throws Exception {
        LaunchRequest request = validRequest(CLIENT_TOKEN, PAYLOAD_HASH);

        AdmissionResult result = admissionService.admit(request, testPrincipal());

        for (String id : result.instanceIds()) {
            assertTrue(id.startsWith("i-"), "Expected instance ID to start with 'i-', got: " + id);
        }
    }

    // ── Idempotency — duplicate ClientToken with same payload ─────────────────

    @Test
    void admit_duplicateClientTokenSamePayload_returnsCachedResult()
            throws Exception {
        LaunchRequest request = validRequest(CLIENT_TOKEN, PAYLOAD_HASH);
        Principal principal = testPrincipal();

        AdmissionResult first = admissionService.admit(request, principal);
        AdmissionResult second = admissionService.admit(request, principal);

        assertTrue(second.fromCache());
        assertEquals(first.instanceIds(), second.instanceIds());
    }

    @Test
    void admit_duplicateClientTokenSamePayload_doesNotPersistTwice()
            throws Exception {
        LaunchRequest request = validRequest(CLIENT_TOKEN, PAYLOAD_HASH);
        Principal principal = testPrincipal();

        admissionService.admit(request, principal);
        admissionService.admit(request, principal);

        // Only one record should exist for this requestId
        assertEquals(1, launchRequestRepository
                .findByAccountAndRegion(ACCOUNT_ID, REGION).size());
    }

    // ── Idempotency — duplicate ClientToken with different payload ────────────

    @Test
    void admit_duplicateClientTokenDifferentPayload_throwsIdempotentParameterMismatch()
            throws Exception {
        LaunchRequest first = validRequest(CLIENT_TOKEN, "hash-original");
        LaunchRequest second = validRequest(CLIENT_TOKEN, "hash-different");
        Principal principal = testPrincipal();

        admissionService.admit(first, principal);

        assertThrows(IdempotentParameterMismatchException.class,
                () -> admissionService.admit(second, principal));
    }

    @Test
    void admit_mismatchException_messageContainsClientToken() throws Exception {
        LaunchRequest first = validRequest(CLIENT_TOKEN, "hash-original");
        LaunchRequest second = validRequest(CLIENT_TOKEN, "hash-different");
        Principal principal = testPrincipal();

        admissionService.admit(first, principal);

        IdempotentParameterMismatchException ex = assertThrows(
                IdempotentParameterMismatchException.class,
                () -> admissionService.admit(second, principal));

        assertTrue(ex.getMessage().contains(CLIENT_TOKEN));
    }

    // ── Parameter validation — invalid InstanceType ───────────────────────────

    @Test
    void admit_unknownInstanceType_throwsAdmissionException() {
        LaunchRequest request = requestWithInstanceType("t99.unknown");

        assertThrows(AdmissionException.class,
                () -> admissionService.admit(request, testPrincipal()));
    }

    @Test
    void admit_unknownInstanceType_exceptionMessageDescribesParameter() {
        LaunchRequest request = requestWithInstanceType("t99.unknown");

        AdmissionException ex = assertThrows(AdmissionException.class,
                () -> admissionService.admit(request, testPrincipal()));

        assertTrue(ex.getMessage().contains("instanceTypeId"));
        assertTrue(ex.getMessage().contains("t99.unknown"));
    }

    // ── Parameter validation — invalid Image ─────────────────────────────────

    @Test
    void admit_unknownImage_throwsAdmissionException() {
        LaunchRequest request = requestWithImage("ami-nonexistent");

        assertThrows(AdmissionException.class,
                () -> admissionService.admit(request, testPrincipal()));
    }

    @Test
    void admit_unknownImage_exceptionMessageDescribesParameter() {
        LaunchRequest request = requestWithImage("ami-nonexistent");

        AdmissionException ex = assertThrows(AdmissionException.class,
                () -> admissionService.admit(request, testPrincipal()));

        assertTrue(ex.getMessage().contains("imageId"));
        assertTrue(ex.getMessage().contains("ami-nonexistent"));
    }

    // ── Parameter validation — invalid Subnet ────────────────────────────────

    @Test
    void admit_unknownSubnet_throwsAdmissionException() {
        LaunchRequest request = requestWithSubnet("subnet-nonexistent");

        assertThrows(AdmissionException.class,
                () -> admissionService.admit(request, testPrincipal()));
    }

    @Test
    void admit_unknownSubnet_exceptionMessageDescribesParameter() {
        LaunchRequest request = requestWithSubnet("subnet-nonexistent");

        AdmissionException ex = assertThrows(AdmissionException.class,
                () -> admissionService.admit(request, testPrincipal()));

        assertTrue(ex.getMessage().contains("subnetId"));
        assertTrue(ex.getMessage().contains("subnet-nonexistent"));
    }

    // ── Authorization failure ─────────────────────────────────────────────────

    @Test
    void admit_unauthorizedPrincipal_throwsAccessDeniedException() {
        AdmissionService denyService = new AdmissionService(
                new IdempotencyStore(new LockManager(new InMemoryLockRepository())),
                launchRequestRepository,
                instanceTypeRepository,
                imageRepository,
                subnetRepository,
                denyAllPep);

        assertThrows(AccessDeniedException.class,
                () -> denyService.admit(validRequest(CLIENT_TOKEN, PAYLOAD_HASH), testPrincipal()));
    }

    @Test
    void admit_unauthorizedPrincipal_doesNotPersistLaunchRequest() {
        AdmissionService denyService = new AdmissionService(
                new IdempotencyStore(new LockManager(new InMemoryLockRepository())),
                launchRequestRepository,
                instanceTypeRepository,
                imageRepository,
                subnetRepository,
                denyAllPep);
        LaunchRequest request = validRequest(CLIENT_TOKEN, PAYLOAD_HASH);

        try {
            denyService.admit(request, testPrincipal());
        } catch (Exception ignored) {
        }

        assertTrue(launchRequestRepository.findById(request.requestId()).isEmpty());
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private LaunchRequest validRequest(String clientToken, String payloadHash) {
        return new LaunchRequest(
                "req-" + clientToken,
                ACCOUNT_ID,
                REGION,
                clientToken,
                "t3.micro",
                "ami-001",
                "subnet-001",
                List.of(),
                List.of(),
                null,
                1,
                1,
                null,
                null,
                Map.of(),
                System.currentTimeMillis(),
                payloadHash);
    }

    private LaunchRequest requestWithInstanceType(String instanceTypeId) {
        return new LaunchRequest(
                "req-type-test",
                ACCOUNT_ID,
                REGION,
                "token-type-test",
                instanceTypeId,
                "ami-001",
                "subnet-001",
                List.of(),
                List.of(),
                null,
                1,
                1,
                null,
                null,
                Map.of(),
                System.currentTimeMillis(),
                "hash-type-test");
    }

    private LaunchRequest requestWithImage(String imageId) {
        return new LaunchRequest(
                "req-img-test",
                ACCOUNT_ID,
                REGION,
                "token-img-test",
                "t3.micro",
                imageId,
                "subnet-001",
                List.of(),
                List.of(),
                null,
                1,
                1,
                null,
                null,
                Map.of(),
                System.currentTimeMillis(),
                "hash-img-test");
    }

    private LaunchRequest requestWithSubnet(String subnetId) {
        return new LaunchRequest(
                "req-subnet-test",
                ACCOUNT_ID,
                REGION,
                "token-subnet-test",
                "t3.micro",
                "ami-001",
                subnetId,
                List.of(),
                List.of(),
                null,
                1,
                1,
                null,
                null,
                Map.of(),
                System.currentTimeMillis(),
                "hash-subnet-test");
    }

    private Principal testPrincipal() {
        return new Principal() {
            @Override public String getId() { return "user-1"; }
            @Override public String getAccountId() { return ACCOUNT_ID; }
            @Override public String getOrgId() { return "mycloud"; }
            @Override public Set<String> getRoles() { return Set.of("admin"); }
        };
    }

    /**
     * Builds a PolicyEnforcementPoint that always grants or denies based on the given effect.
     * Uses a real PolicyRepository with a wildcard policy attached to the "admin" role.
     */
    private PolicyEnforcementPoint buildPep(Effect effect) {
        InMemoryPolicyRepository policyRepo = new InMemoryPolicyRepository();
        PolicyStatement statement = new PolicyStatement(
                effect,
                Set.of("compute:*"),
                Set.of("*"),
                null);
        Policy policy = new Policy("policy-" + effect.name(), effect.name() + "-all", List.of(statement));
        policyRepo.save(policy);
        policyRepo.attachToRole(policy.getId(), "admin");
        PolicyDecisionPoint pdp = new PolicyDecisionPoint(policyRepo);
        return new PolicyEnforcementPoint(pdp);
    }
}

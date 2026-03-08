package com.mycloud.compute;

import com.mycloud.compute.admission.AdmissionService;
import com.mycloud.compute.admission.IdempotencyStore;
import com.mycloud.compute.admission.LaunchRequest;
import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.api.ComputeAPI;
import com.mycloud.compute.health.HealthMonitor;
import com.mycloud.compute.health.ZombieDetector;
import com.mycloud.compute.instance.InstanceType;
import com.mycloud.compute.lifecycle.InstanceStateMachine;
import com.mycloud.compute.metadata.MetadataService;
import com.mycloud.compute.metering.MeteringService;
import com.mycloud.compute.orchestration.Orchestrator;
import com.mycloud.compute.placement.HostCandidate;
import com.mycloud.compute.placement.PlacementService;
import com.mycloud.compute.placement.SpreadStrategy;
import com.mycloud.compute.repository.InMemoryHostRepository;
import com.mycloud.compute.repository.InMemoryImageRepository;
import com.mycloud.compute.repository.InMemoryInstanceRepository;
import com.mycloud.compute.repository.InMemoryInstanceTypeRepository;
import com.mycloud.compute.repository.InMemoryLaunchRequestRepository;
import com.mycloud.compute.repository.InMemoryLifecycleEventRepository;
import com.mycloud.compute.repository.InMemoryUsageRecordRepository;
import com.mycloud.compute.repository.InMemoryVolumeRepository;
import com.mycloud.compute.storage.Image;
import com.mycloud.compute.storage.StorageService;
import com.mycloud.compute.vmm.MockVMMProviderFactory;
import com.mycloud.compute.vmm.VMMProviderFactory;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.security.iam.PolicyEnforcementPoint;
import com.mycloud.vpc.integration.NetworkProvider;
import com.mycloud.vpc.integration.VpcNetworkProvider;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.AttachmentRepository;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryNetworkAclRepository;
import com.mycloud.vpc.repository.InMemoryRouteDomainRepository;
import com.mycloud.vpc.repository.InMemorySecurityGroupRepository;
import com.mycloud.vpc.repository.InMemorySubnetRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;
import com.mycloud.vpc.repository.NetworkAclRepository;
import com.mycloud.vpc.repository.RouteDomainRepository;
import com.mycloud.vpc.repository.SecurityGroupRepository;
import com.mycloud.vpc.repository.SubnetRepository;
import com.mycloud.vpc.repository.VirtualNetworkRepository;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.intent.CidrBlock;
import com.mycloud.vpc.intent.Subnet;
import com.mycloud.core.identity.Principal;

import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * Pure-Java factory that wires all compute service components together.
 * Network operations are delegated to the VPC module via {@link VpcNetworkProvider}.
 *
 * Requirements: 14.5, 14.7
 */
public final class ComputeServiceFactory {

    private ComputeServiceFactory() {}

    /**
     * Creates and wires all compute service components from the given configuration.
     */
    public static ComputeServiceContext create(ComputeServiceConfig config) {
        Objects.requireNonNull(config, "config must not be null");
        Objects.requireNonNull(config.lockManager(), "lockManager must not be null");
        Objects.requireNonNull(config.serviceRegistry(), "serviceRegistry must not be null");
        Objects.requireNonNull(config.loadBalancer(), "loadBalancer must not be null");

        // 1. Compute in-memory repositories
        InMemoryInstanceRepository instanceRepo = new InMemoryInstanceRepository();
        InMemoryImageRepository imageRepo = new InMemoryImageRepository();
        InMemoryInstanceTypeRepository instanceTypeRepo = new InMemoryInstanceTypeRepository();
        InMemoryVolumeRepository volumeRepo = new InMemoryVolumeRepository();
        InMemoryHostRepository hostRepo = new InMemoryHostRepository();
        InMemoryLaunchRequestRepository launchRequestRepo = new InMemoryLaunchRequestRepository();
        InMemoryUsageRecordRepository usageRecordRepo = new InMemoryUsageRecordRepository();
        InMemoryLifecycleEventRepository lifecycleEventRepo = new InMemoryLifecycleEventRepository();

        // 2. VPC module repositories
        VirtualNetworkRepository vnRepo = new InMemoryVirtualNetworkRepository();
        SubnetRepository subnetRepo = new InMemorySubnetRepository();
        AttachmentRepository attachmentRepo = new InMemoryAttachmentRepository();
        RouteDomainRepository routeDomainRepo = new InMemoryRouteDomainRepository();
        SecurityGroupRepository sgRepo = new InMemorySecurityGroupRepository();
        NetworkAclRepository naclRepo = new InMemoryNetworkAclRepository();

        // 3. VpcService and NetworkProvider
        VpcService vpcService = new VpcService(
                vnRepo, subnetRepo, attachmentRepo,
                routeDomainRepo, sgRepo, naclRepo,
                config.lockManager());
        NetworkProvider networkProvider = new VpcNetworkProvider(vpcService, attachmentRepo);

        // 4. InstanceStateMachine
        InstanceStateMachine stateMachine = new InstanceStateMachine(lifecycleEventRepo);

        // 5. MeteringService
        MetricsCollector metricsCollector = config.metricsCollector();
        MeteringService meteringService = buildMeteringService(usageRecordRepo, instanceRepo, metricsCollector);
        stateMachine.addObserver(meteringService);

        // 6. HealthMonitor
        ZombieDetector zombieDetector = new ZombieDetector(instanceRepo);
        HealthMonitor healthMonitor = buildHealthMonitor(zombieDetector, instanceRepo, metricsCollector);

        // 7. StorageService and MetadataService
        StorageService storageService = new StorageService(volumeRepo, imageRepo);
        MetadataService metadataService = new MetadataService();

        // 8. AdmissionService
        IdempotencyStore idempotencyStore = new IdempotencyStore(config.lockManager());
        PolicyEnforcementPoint effectivePep = config.pep() != null ? config.pep() : buildAllowAllPep();
        AdmissionService admissionService = new AdmissionService(
                idempotencyStore, launchRequestRepo, instanceTypeRepo, imageRepo, subnetRepo,
                effectivePep);

        // 9. PlacementService
        PlacementService placementService = new PlacementService(
                hostRepo, config.lockManager(), new SpreadStrategy());

        // 10. Orchestrator
        Orchestrator orchestrator = new Orchestrator(
                admissionService, placementService, networkProvider, storageService,
                metadataService, stateMachine, instanceRepo, imageRepo, subnetRepo,
                instanceTypeRepo, config.loadBalancer(), metricsCollector);

        // 11. ComputeAPI
        ComputeAPI computeAPI = new ComputeAPI(
                orchestrator, stateMachine, instanceRepo, storageService,
                admissionService, config.pep(), metricsCollector);

        // 12. Seed demo data (skipped when seedDemoData=false, e.g. in tests)
        VMMProviderFactory vmmFactory = config.vmmProviderFactorySupplier() != null
                ? config.vmmProviderFactorySupplier().get()
                : new MockVMMProviderFactory();
        if (config.seedDemoData()) {
            seedDemoData(instanceTypeRepo, imageRepo, vpcService, subnetRepo, hostRepo,
                    orchestrator, config.serviceRegistry(), vmmFactory);
        }

        // 13. Register routes if routeTable is provided
        if (config.routeTable() != null) {
            registerRoutes(config.routeTable());
        }

        return new ComputeServiceContext(
                orchestrator, stateMachine, meteringService, healthMonitor,
                computeAPI, List.of(), instanceRepo);
    }

    private static MeteringService buildMeteringService(
            InMemoryUsageRecordRepository usageRecordRepo,
            InMemoryInstanceRepository instanceRepo,
            MetricsCollector metricsCollector) {
        if (metricsCollector != null) {
            return new MeteringService(usageRecordRepo, instanceRepo, metricsCollector);
        }
        return new MeteringService(usageRecordRepo, instanceRepo,
                new com.mycloud.observability.MetricsCollector(
                        new com.mycloud.observability.repository.InMemoryMetricsRepository()));
    }

    private static HealthMonitor buildHealthMonitor(
            ZombieDetector zombieDetector,
            InMemoryInstanceRepository instanceRepo,
            MetricsCollector metricsCollector) {
        MetricsCollector mc = metricsCollector != null ? metricsCollector
                : new com.mycloud.observability.MetricsCollector(
                        new com.mycloud.observability.repository.InMemoryMetricsRepository());
        return new HealthMonitor(zombieDetector, instanceRepo, mc);
    }

    private static void registerRoutes(RouteTable routeTable) {
        routeTable.register(new RouteConfig("/compute/RunInstances", "POST", "compute-api", null, null));
        routeTable.register(new RouteConfig("/compute/StopInstances", "POST", "compute-api", null, null));
        routeTable.register(new RouteConfig("/compute/StartInstances", "POST", "compute-api", null, null));
        routeTable.register(new RouteConfig("/compute/RebootInstances", "POST", "compute-api", null, null));
        routeTable.register(new RouteConfig("/compute/TerminateInstances", "POST", "compute-api", null, null));
        routeTable.register(new RouteConfig("/compute/DescribeInstances", "GET", "compute-api", null, null));
        routeTable.register(new RouteConfig("/compute/DescribeInstanceStatus", "GET", "compute-api", null, null));
    }

    /** Seeds demo instance types, images, VPC network resources, and mock host agents. */
    private static void seedDemoData(
            InMemoryInstanceTypeRepository instanceTypeRepo,
            InMemoryImageRepository imageRepo,
            VpcService vpcService,
            SubnetRepository subnetRepo,
            InMemoryHostRepository hostRepo,
            Orchestrator orchestrator,
            com.mycloud.discovery.ServiceRegistry serviceRegistry,
            VMMProviderFactory vmmFactory) {

        // Instance types
        instanceTypeRepo.save(new InstanceType("t3.micro",   2,   1024, "x86_64", "general"));
        instanceTypeRepo.save(new InstanceType("t3.small",   2,   2048, "x86_64", "general"));
        instanceTypeRepo.save(new InstanceType("t3.medium",  2,   4096, "x86_64", "general"));
        instanceTypeRepo.save(new InstanceType("m5.large",   2,   8192, "x86_64", "general"));
        instanceTypeRepo.save(new InstanceType("m5.xlarge",  4,  16384, "x86_64", "general"));
        instanceTypeRepo.save(new InstanceType("m5.2xlarge", 8,  32768, "x86_64", "general"));
        instanceTypeRepo.save(new InstanceType("c5.large",   2,   4096, "x86_64", "compute"));
        instanceTypeRepo.save(new InstanceType("c5.xlarge",  4,   8192, "x86_64", "compute"));
        instanceTypeRepo.save(new InstanceType("r5.large",   2,  16384, "x86_64", "memory"));
        instanceTypeRepo.save(new InstanceType("r5.xlarge",  4,  32768, "x86_64", "memory"));

        // Images (AMIs)
        long now = System.currentTimeMillis();
        imageRepo.save(new Image("ami-amazon-linux-2",  "Amazon Linux 2",       "Amazon Linux 2 AMI",       "x86_64", 8,  "amazon", now));
        imageRepo.save(new Image("ami-ubuntu-22",       "Ubuntu 22.04 LTS",     "Ubuntu Server 22.04 LTS",  "x86_64", 10, "canonical", now));
        imageRepo.save(new Image("ami-debian-12",       "Debian 12",            "Debian 12 (Bookworm)",     "x86_64", 10, "debian", now));

        // VPC + Subnets via VpcService
        VirtualNetwork defaultVpc = vpcService.createVirtualNetwork(
                "system", "10.0.0.0/16", "us-east-1");
        vpcService.createSubnet(defaultVpc.virtualNetworkId(), "10.0.1.0/24", "us-east-1a");
        vpcService.createSubnet(defaultVpc.virtualNetworkId(), "10.0.2.0/24", "us-east-1b");
        vpcService.createSubnet(defaultVpc.virtualNetworkId(), "10.0.3.0/24", "us-east-1c");

        // Host candidates
        hostRepo.save(new HostCandidate("host-01", "us-east-1a", 64, 262144L, 64, 262144L, Map.of("hardwareProfile", "general")));
        hostRepo.save(new HostCandidate("host-02", "us-east-1b", 64, 262144L, 64, 262144L, Map.of("hardwareProfile", "general")));
        hostRepo.save(new HostCandidate("host-03", "us-east-1c", 32, 131072L, 32, 131072L, Map.of("hardwareProfile", "compute")));
        hostRepo.save(new HostCandidate("host-04", "us-east-1a", 32, 262144L, 32, 262144L, Map.of("hardwareProfile", "memory")));

        // Register a HostAgent per host
        for (String hostId : List.of("host-01", "host-02", "host-03", "host-04")) {
            String az = hostRepo.findById(hostId).map(HostCandidate::availabilityZone).orElse("us-east-1a");
            HostAgent agent = new HostAgent(hostId, vmmFactory, serviceRegistry);
            agent.start("localhost", 9090, Map.of(
                    "az", az,
                    "vcpus_total", "64",
                    "memory_total_mb", "262144",
                    "hardwareProfile", "general"));
            orchestrator.registerHostAgent(hostId, agent);
        }

        // Seed demo instances so they appear in the frontend
        Subnet subnet1a = subnetRepo.findByVirtualNetworkId(defaultVpc.virtualNetworkId())
                .stream().filter(s -> "us-east-1a".equals(s.availabilityZone())).findFirst().orElse(null);
        if (subnet1a != null) {
            Principal systemPrincipal = new Principal() {
                @Override public String getId() { return "system"; }
                @Override public String getAccountId() { return "system"; }
                @Override public String getOrgId() { return "mycloud"; }
                @Override public java.util.Set<String> getRoles() { return java.util.Set.of("admin"); }
            };

            LaunchRequest appReq = new LaunchRequest(
                    java.util.UUID.randomUUID().toString(), "system", "us-east-1",
                    "seed-app-" + now, "t3.micro", "ami-ubuntu-22", subnet1a.subnetId(),
                    List.of(), List.of(), null, 1, 1, null, "us-east-1a",
                    Map.of("Name", "web-server", "Role", "app"), now, "seed-app");
            LaunchRequest dbReq = new LaunchRequest(
                    java.util.UUID.randomUUID().toString(), "system", "us-east-1",
                    "seed-db-" + now, "t3.micro", "ami-ubuntu-22", subnet1a.subnetId(),
                    List.of(), List.of(), null, 1, 1, null, "us-east-1a",
                    Map.of("Name", "database", "Role", "db"), now, "seed-db");

            for (LaunchRequest req : List.of(appReq, dbReq)) {
                Thread t = new Thread(() -> {
                    try {
                        orchestrator.orchestrate(req, systemPrincipal);
                    } catch (Exception e) {
                        // Seed instance launch failed — non-fatal
                    }
                }, "seed-" + req.tags().get("Name"));
                t.setDaemon(true);
                t.start();
            }
        }
    }

    /** Builds a PEP that allows all compute actions — used when no PEP is configured. */
    private static PolicyEnforcementPoint buildAllowAllPep() {
        com.mycloud.core.repository.InMemoryPolicyRepository policyRepo =
                new com.mycloud.core.repository.InMemoryPolicyRepository();
        com.mycloud.core.policy.PolicyStatement statement = new com.mycloud.core.policy.PolicyStatement(
                com.mycloud.core.policy.Effect.ALLOW,
                java.util.Set.of("compute:*"),
                java.util.Set.of("*"),
                null);
        com.mycloud.core.policy.Policy policy = new com.mycloud.core.policy.Policy(
                "policy-allow-all", "allow-all", java.util.List.of(statement));
        policyRepo.save(policy);
        policyRepo.attachToRole(policy.getId(), "admin");
        com.mycloud.security.iam.PolicyDecisionPoint pdp =
                new com.mycloud.security.iam.PolicyDecisionPoint(policyRepo);
        return new PolicyEnforcementPoint(pdp);
    }
}

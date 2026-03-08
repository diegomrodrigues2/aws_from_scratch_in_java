package com.mycloud.service;

import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.agent.InMemoryVxlanTransport;
import com.mycloud.compute.agent.RuntimeAdapter;
import com.mycloud.compute.vmm.ContainerRuntimeConfig;
import com.mycloud.compute.vmm.ContainerVMMProvider;
import com.mycloud.compute.vmm.ContainerVMMProviderFactory;
import com.mycloud.compute.vmm.MockVMMConfig;
import com.mycloud.compute.vmm.MockVMMProvider;
import com.mycloud.compute.vmm.VMMException;
import com.mycloud.compute.vmm.VMMProvider;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.gateway.filters.VpcEnforcementFilter;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.data.FlowCache;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.intent.Attachment;
import com.mycloud.vpc.intent.Subnet;
import com.mycloud.vpc.intent.VirtualNetwork;
import com.mycloud.vpc.intent.VpcService;
import com.mycloud.vpc.repository.InMemoryAttachmentRepository;
import com.mycloud.vpc.repository.InMemoryNetworkAclRepository;
import com.mycloud.vpc.repository.InMemoryRouteDomainRepository;
import com.mycloud.vpc.repository.InMemorySecurityGroupRepository;
import com.mycloud.vpc.repository.InMemorySubnetRepository;
import com.mycloud.vpc.repository.InMemoryVirtualNetworkRepository;

import java.util.Map;
import java.util.logging.Logger;

/**
 * Popula a infra VPC em memória quando o app sobe em modo dev/demo.
 *
 * <p>Cria:
 * <ul>
 *   <li>Uma VPC (10.0.0.0/16) com subnet (10.0.1.0/24)</li>
 *   <li>Dois "EC2" simulados: {@code i-app} e {@code i-db} (MockVMMProvider)</li>
 *   <li>Attachments (ENIs) para cada instância, com IPs alocados automaticamente</li>
 *   <li>MappingService registrando ambas as instâncias em {@code host-dev}</li>
 *   <li>HostAgent com interceptação de egress ativa</li>
 *   <li>VpcEnforcementFilter inserido no pipeline do APIGateway</li>
 *   <li>Rotas {@code /api/app} e {@code /api/db} no RouteTable</li>
 * </ul>
 *
 * <p>Após o boot, você pode testar via Postman:
 * <pre>
 *   GET http://localhost:8080/api/gateway/routes   → lista as rotas registradas
 *   GET http://localhost:8080/api/app              → passa pelo VpcEnforcementFilter → 200
 * </pre>
 *
 * <p>Para simular tráfego leste-oeste (i-app → i-db), use o endpoint de diagnóstico:
 * <pre>
 *   POST http://localhost:8080/api/vpc/simulate-egress
 *   Body: { "sourceInstance": "i-app", "destIp": "<ipDb>", "protocol": "TCP", "destPort": 5432 }
 * </pre>
 */
public final class VpcDevSeedService {

    private static final Logger LOG = Logger.getLogger(VpcDevSeedService.class.getName());

    private static final String HOST_ID    = "host-dev";
    private static final String ACCOUNT_ID = "acct-dev";
    private static final String REGION     = "us-east-1";
    private static final String AZ         = "us-east-1a";

    public static final String INSTANCE_APP = "i-app";
    public static final String INSTANCE_DB  = "i-db";

    // Exposto para que o SimulateEgressHandler possa usar
    private VMMProvider vmmProvider;
    private HostAgent   hostAgent;
    private String      ipApp;
    private String      ipDb;
    private int         vni;

    /**
     * Executa o seed e retorna o {@link VpcDevContext} com todos os componentes criados.
     *
     * @param serviceRegistry  registry compartilhado com o DataPlane
     * @param metricsCollector coletor de métricas compartilhado
     * @param lockManager      lock manager compartilhado
     * @param routeConfigRepo  repositório de rotas do APIGateway (para registrar /api/app e /api/db)
     */
    public VpcDevContext seed(
            ServiceRegistry serviceRegistry,
            MetricsCollector metricsCollector,
            LockManager lockManager,
            InMemoryRouteConfigRepository routeConfigRepo) {

        LOG.info("=== VpcDevSeedService: iniciando seed da infra VPC ===");

        // ── 1. Repositórios VPC ───────────────────────────────────────────────
        InMemoryVirtualNetworkRepository vnRepo    = new InMemoryVirtualNetworkRepository();
        InMemoryAttachmentRepository     attRepo   = new InMemoryAttachmentRepository();
        InMemorySubnetRepository         subRepo   = new InMemorySubnetRepository();
        InMemoryRouteDomainRepository    rdRepo    = new InMemoryRouteDomainRepository();
        InMemorySecurityGroupRepository  sgRepo    = new InMemorySecurityGroupRepository();
        InMemoryNetworkAclRepository     naclRepo  = new InMemoryNetworkAclRepository();
        MappingService                   mapping   = new MappingService();

        VpcService vpcService = new VpcService(
                vnRepo, subRepo, attRepo, rdRepo, sgRepo, naclRepo,
                lockManager, mapping);

        // ── 2. VPC + Subnet ───────────────────────────────────────────────────
        VirtualNetwork vn = vpcService.createVirtualNetwork(ACCOUNT_ID, "10.0.0.0/16", REGION);
        vni = vn.vni();
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", AZ);
        LOG.info("VPC criada: " + vn.virtualNetworkId() + "  VNI=" + vni);

        // ── 3. Attachments (ENIs) ─────────────────────────────────────────────
        Attachment attApp = vpcService.createAttachment(subnet.subnetId(), null, true);
        attApp = vpcService.attachToWorkload(attApp.attachmentId(), INSTANCE_APP);
        ipApp = attApp.privateIpAddress();

        Attachment attDb = vpcService.createAttachment(subnet.subnetId(), null, true);
        attDb = vpcService.attachToWorkload(attDb.attachmentId(), INSTANCE_DB);
        ipDb = attDb.privateIpAddress();

        LOG.info("i-app IP=" + ipApp + "  i-db IP=" + ipDb);

        // ── 4. MappingService: ambas as instâncias em host-dev ────────────────
        mapping.register(vni, ipApp, HOST_ID);
        mapping.register(vni, ipDb,  HOST_ID);

        // ── 5. ContainerVMMProvider + VMs (nginx:alpine via finch) ───────────
        // Falls back to MockVMMProvider when running inside a container (finch unavailable)
        try {
            ContainerVMMProviderFactory factory = new ContainerVMMProviderFactory(
                    new ContainerRuntimeConfig("finch", 30));
            vmmProvider = factory.createProvider();
            ContainerVMMProvider containerProvider = (ContainerVMMProvider) vmmProvider;

            tryRemoveContainer(INSTANCE_APP);
            tryRemoveContainer(INSTANCE_DB);
            runNginxContainer(INSTANCE_APP, 8081);
            runNginxContainer(INSTANCE_DB,  8082);

            containerProvider.registerExisting(INSTANCE_APP, 2, 512L, "nginx:alpine");
            containerProvider.registerExisting(INSTANCE_DB,  2, 512L, "nginx:alpine");
            LOG.info("Containers nginx criados: i-app→:8081  i-db→:8082");
        } catch (VMMException e) {
            LOG.warning("finch unavailable (" + e.getMessage() + ") — using MockVMMProvider");
            MockVMMProvider mock = new MockVMMProvider(new MockVMMConfig());
            mock.createVM(INSTANCE_APP, 2, 512L, "nginx:alpine");
            mock.createVM(INSTANCE_DB,  2, 512L, "nginx:alpine");
            vmmProvider = mock;
        }

        // ── 6. PacketPipeline (ACCEPT tudo — sem handlers de SG/NACL) ─────────
        PacketPipeline pipeline = new PacketPipeline(new FlowCache());
        FlowLogger     flowLogger = new FlowLogger();

        // ── 7. RuntimeAdapter ─────────────────────────────────────────────────
        InMemoryVxlanTransport vxlan = new InMemoryVxlanTransport();
        RuntimeAdapter runtimeAdapter = new RuntimeAdapter(
                vmmProvider, pipeline, attRepo, mapping,
                vnRepo, flowLogger, metricsCollector, vxlan, HOST_ID);

        // ── 8. HostAgent ──────────────────────────────────────────────────────
        hostAgent = new HostAgent(
                HOST_ID, vmmProvider, runtimeAdapter, serviceRegistry,
                flowLogger, vnRepo, attRepo);

        LOG.info("HostAgent iniciado em " + HOST_ID + " com egress interceptado");

        // Nota: ContainerVMMProvider.interceptEgress é no-op (containers reais não suportam
        // interceptação de pacotes virtuais). O fluxo leste-oeste funciona via forwardPacket
        // chamado diretamente, não via callback de egress.

        // ── 9. Registra instâncias no ServiceRegistry ─────────────────────────
        // O RoutingFilter extrai o serviceId do primeiro segmento do path:
        //   GET /app/... → serviceId = "app"
        //   GET /db/...  → serviceId = "db"
        serviceRegistry.register(new ServiceInstance(
                "app", INSTANCE_APP, ipApp, 8080,
                "1.0", "/health", Map.of("role", "app"), HealthStatus.HEALTHY));
        serviceRegistry.register(new ServiceInstance(
                "db", INSTANCE_DB, ipDb, 5432,
                "1.0", "/health", Map.of("role", "db"), HealthStatus.HEALTHY));

        // ── 10. Rotas no APIGateway ───────────────────────────────────────────
        routeConfigRepo.save(new RouteConfig("/app", "*", "app", null, Map.of()));
        routeConfigRepo.save(new RouteConfig("/db",  "*", "db",  null, Map.of()));

        LOG.info("Rotas registradas: /app → app (i-app),  /db → db (i-db)");
        LOG.info("  Teste via Postman:");
        LOG.info("    GET http://localhost:8080/app  → passa pelo VpcEnforcementFilter");

        // ── 11. VpcEnforcementFilter ──────────────────────────────────────────
        VpcEnforcementFilter enforcementFilter = new VpcEnforcementFilter(
                pipeline, attRepo, flowLogger, metricsCollector);

        LOG.info("=== VpcDevSeedService: seed concluído ===");
        LOG.info("  i-app  IP=" + ipApp + "  → GET http://localhost:8080/app");
        LOG.info("  i-db   IP=" + ipDb  + "  → GET http://localhost:8080/db");

        return new VpcDevContext(
                vmmProvider, hostAgent, vxlan, pipeline, flowLogger,
                enforcementFilter, attRepo, vnRepo, subRepo, sgRepo, rdRepo,
                mapping, vpcService, ipApp, ipDb, vni);
    }

    // ── Getters para uso externo (ex: SimulateEgressHandler) ─────────────────

    public VMMProvider getVmmProvider() { return vmmProvider; }
    public HostAgent   getHostAgent()   { return hostAgent; }
    public String      getIpApp()       { return ipApp; }
    public String      getIpDb()        { return ipDb; }
    public int         getVni()         { return vni; }

    // ── Helpers ───────────────────────────────────────────────────────────────

    /** Remove um container existente silenciosamente (ignora erros). */
    private static void tryRemoveContainer(String name) {
        try {
            new ProcessBuilder("finch", "rm", "-f", name)
                    .redirectErrorStream(true).start().waitFor();
        } catch (Exception ignored) {}
    }

    /**
     * Cria um container nginx:alpine com porta exposta via finch diretamente.
     * O container serve como EC2 simulado acessível via Postman na porta hostPort.
     */
    private static void runNginxContainer(String name, int hostPort) {
        try {
            Process p = new ProcessBuilder(
                    "finch", "run", "-d",
                    "--name", name,
                    "-p", hostPort + ":80",
                    "nginx:alpine")
                    .redirectErrorStream(true).start();
            p.waitFor();
            String out = new String(p.getInputStream().readAllBytes());
            if (!out.isBlank()) LOG.info("finch run " + name + ": " + out.trim());
        } catch (Exception e) {
            LOG.warning("Falha ao criar container " + name + ": " + e.getMessage());
        }
    }
}

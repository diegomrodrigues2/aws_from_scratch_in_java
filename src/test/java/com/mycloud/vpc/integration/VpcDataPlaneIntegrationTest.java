package com.mycloud.vpc.integration;

import com.mycloud.balancer.LoadBalancer;
import com.mycloud.balancer.RoundRobinStrategy;
import com.mycloud.compute.agent.HostAgent;
import com.mycloud.compute.agent.InMemoryVxlanTransport;
import com.mycloud.compute.agent.RuntimeAdapter;
import com.mycloud.compute.vmm.MockVMMConfig;
import com.mycloud.compute.vmm.MockVMMProvider;
import com.mycloud.discovery.HealthStatus;
import com.mycloud.discovery.ServiceInstance;
import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;
import com.mycloud.gateway.filters.RoutingFilter;
import com.mycloud.gateway.filters.VpcEnforcementFilter;
import com.mycloud.gateway.repository.InMemoryRouteConfigRepository;
import com.mycloud.gateway.routing.APIGateway;
import com.mycloud.gateway.routing.RouteConfig;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.lock.LockManager;
import com.mycloud.lock.repository.InMemoryLockRepository;
import com.mycloud.observability.MetricsCollector;
import com.mycloud.observability.repository.InMemoryMetricsRepository;
import com.mycloud.vpc.control.MappingService;
import com.mycloud.vpc.data.FlowAction;
import com.mycloud.vpc.data.FlowCache;
import com.mycloud.vpc.data.FlowLogger;
import com.mycloud.vpc.data.PacketContext;
import com.mycloud.vpc.data.PacketPipeline;
import com.mycloud.vpc.data.VirtualPacket;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Teste de integração end-to-end do VPC Data Plane.
 *
 * Topologia:
 *   VPC 10.0.0.0/16  (VNI alocado pelo VpcService)
 *   └── subnet 10.0.1.0/24  (us-east-1a)
 *       ├── i-app  → 10.0.1.x  (host-1)  — registrado no Gateway como "app-service"
 *       └── i-db   → 10.0.1.y  (host-1)  — destino leste-oeste
 *
 * Fluxos testados:
 *   1. Norte-Sul ACCEPT  : GET /api/app → VpcEnforcementFilter → 200
 *   2. Norte-Sul REJECT  : pipeline bloqueante → 403 + FlowLog
 *   3. Leste-Oeste local : i-app egress → RuntimeAdapter → deliverPacket(i-db)
 *   4. Leste-Oeste VXLAN : i-app egress → RuntimeAdapter → VxlanTransport (host remoto)
 *   5. Recepção VXLAN    : HostAgent.receiveVxlan VNI conhecido → deliverPacket
 *   6. Recepção VXLAN    : HostAgent.receiveVxlan VNI desconhecido → descarte + FlowLog
 *   7. Métricas          : gateway.processed e eastwest.processed registradas
 */
class VpcDataPlaneIntegrationTest {

    // ── Constantes de topologia ───────────────────────────────────────────────
    private static final String HOST_ID     = "host-1";
    private static final String REMOTE_HOST = "host-2";
    private static final String ACCOUNT_ID  = "acct-test";
    private static final String REGION      = "us-east-1";
    private static final String AZ          = "us-east-1a";

    private static final String INSTANCE_APP = "i-app";
    private static final String INSTANCE_DB  = "i-db";

    // ── Componentes ───────────────────────────────────────────────────────────
    private MockVMMProvider        vmmProvider;
    private InMemoryVxlanTransport vxlanTransport;
    private MappingService         mappingService;
    private InMemoryAttachmentRepository attachmentRepo;
    private InMemoryVirtualNetworkRepository vnRepo;
    private FlowLogger             flowLogger;
    private MetricsCollector       metricsCollector;
    private PacketPipeline         pipeline;
    private RuntimeAdapter         runtimeAdapter;
    private HostAgent              hostAgent;
    private APIGateway             gateway;

    // IPs alocados dinamicamente pelo VpcService
    private String ipApp;
    private String ipDb;
    private int    vni;

    @BeforeEach
    void setUp() {
        // ── 1. Infra base ─────────────────────────────────────────────────────
        vmmProvider      = new MockVMMProvider(new MockVMMConfig());
        vxlanTransport   = new InMemoryVxlanTransport();
        mappingService   = new MappingService();
        attachmentRepo   = new InMemoryAttachmentRepository();
        vnRepo           = new InMemoryVirtualNetworkRepository();
        flowLogger       = new FlowLogger();
        metricsCollector = new MetricsCollector(new InMemoryMetricsRepository());

        // ── 2. VpcService cria VPC + subnet + attachments ─────────────────────
        LockManager lockManager = new LockManager(new InMemoryLockRepository());
        VpcService vpcService = new VpcService(
                vnRepo,
                new InMemorySubnetRepository(),
                attachmentRepo,
                new InMemoryRouteDomainRepository(),
                new InMemorySecurityGroupRepository(),
                new InMemoryNetworkAclRepository(),
                lockManager,
                mappingService);

        VirtualNetwork vn = vpcService.createVirtualNetwork(ACCOUNT_ID, "10.0.0.0/16", REGION);
        vni = vn.vni();
        Subnet subnet = vpcService.createSubnet(vn.virtualNetworkId(), "10.0.1.0/24", AZ);

        Attachment attApp = vpcService.createAttachment(subnet.subnetId(), null, true);
        attApp = vpcService.attachToWorkload(attApp.attachmentId(), INSTANCE_APP);
        ipApp = attApp.privateIpAddress();

        Attachment attDb = vpcService.createAttachment(subnet.subnetId(), null, true);
        attDb = vpcService.attachToWorkload(attDb.attachmentId(), INSTANCE_DB);
        ipDb = attDb.privateIpAddress();

        // ── 3. MappingService: ambas as instâncias estão em host-1 ────────────
        // (VpcService já registrou "local"; sobrescrevemos com o hostId real)
        mappingService.register(vni, ipApp, HOST_ID);
        mappingService.register(vni, ipDb,  HOST_ID);

        // ── 4. VMs no MockVMMProvider ─────────────────────────────────────────
        vmmProvider.createVM(INSTANCE_APP, 2, 2048L, "nginx:alpine");
        vmmProvider.startVM(INSTANCE_APP);
        vmmProvider.createVM(INSTANCE_DB, 2, 2048L, "nginx:alpine");
        vmmProvider.startVM(INSTANCE_DB);

        // ── 5. PacketPipeline (sem handlers = ACCEPT tudo por padrão) ─────────
        pipeline = new PacketPipeline(new FlowCache());

        // ── 6. RuntimeAdapter ─────────────────────────────────────────────────
        runtimeAdapter = new RuntimeAdapter(
                vmmProvider, pipeline, attachmentRepo, mappingService,
                vnRepo, flowLogger, metricsCollector, vxlanTransport, HOST_ID);

        // ── 7. HostAgent ──────────────────────────────────────────────────────
        ServiceRegistry serviceRegistry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        hostAgent = new HostAgent(
                HOST_ID, vmmProvider, runtimeAdapter, serviceRegistry,
                flowLogger, vnRepo, attachmentRepo);

        // ── 8. Gateway: RoutingFilter + VpcEnforcementFilter ─────────────────
        // O RoutingFilter extrai o serviceId do primeiro segmento do path:
        //   /app/... → serviceId = "app"
        serviceRegistry.register(new ServiceInstance(
                "app", INSTANCE_APP, ipApp, 8080,
                "1.0", "/health", Map.of(), HealthStatus.HEALTHY));

        LoadBalancer lb = new LoadBalancer(serviceRegistry, new RoundRobinStrategy());

        RouteTable routeTable = new RouteTable(new InMemoryRouteConfigRepository());
        routeTable.register(new RouteConfig("/app",  "GET", "app", null, Map.of()));
        routeTable.register(new RouteConfig("/app",  "*",   "app", null, Map.of()));

        gateway = new APIGateway(
                List.of(new RoutingFilter(lb), new VpcEnforcementFilter(
                        pipeline, attachmentRepo, flowLogger, metricsCollector)),
                routeTable);
    }

    // =========================================================================
    // 1. Norte-Sul — ACCEPT
    // =========================================================================

    @Test
    @DisplayName("Norte-Sul: requisição aceita pelo pipeline retorna 200")
    void northSouth_accept_returns200() {
        GatewayRequest req = new GatewayRequest(
                "GET", "/app",
                Map.of("X-Forwarded-For", "203.0.113.5", "Host", "api.mycloud.com:443"),
                new byte[0]);

        GatewayResponse resp = gateway.handle(req);

        assertEquals(200, resp.getStatusCode());
        assertTrue(flowLogger.getRecords().isEmpty(),
                "Nenhum FlowLog para tráfego aceito");
    }

    // =========================================================================
    // 2. Norte-Sul — REJECT
    // =========================================================================

    @Test
    @DisplayName("Norte-Sul: pipeline REJECT retorna 403 e registra FlowLog")
    void northSouth_reject_returns403AndLogs() {
        // Pipeline que sempre rejeita
        PacketPipeline blockingPipeline = new PacketPipeline(new FlowCache()) {
            @Override
            public FlowAction processPacket(PacketContext ctx) {
                ctx.setAction(FlowAction.REJECT);
                return FlowAction.REJECT;
            }
        };

        ServiceRegistry sr = new ServiceRegistry(new InMemoryServiceInstanceRepository(), 30_000L);
        sr.register(new ServiceInstance("app", INSTANCE_APP, ipApp, 8080,
                "1.0", "/health", Map.of(), HealthStatus.HEALTHY));
        LoadBalancer lb = new LoadBalancer(sr, new RoundRobinStrategy());

        RouteTable rt = new RouteTable(new InMemoryRouteConfigRepository());
        rt.register(new RouteConfig("/app", "GET", "app", null, Map.of()));

        APIGateway blockingGateway = new APIGateway(
                List.of(new RoutingFilter(lb),
                        new VpcEnforcementFilter(blockingPipeline, attachmentRepo,
                                flowLogger, metricsCollector)),
                rt);

        GatewayResponse resp = blockingGateway.handle(new GatewayRequest(
                "GET", "/app",
                Map.of("X-Forwarded-For", "203.0.113.5"),
                new byte[0]));

        assertEquals(403, resp.getStatusCode());
        assertEquals("VPC policy denied", new String(resp.getBody()));
        assertFalse(flowLogger.getRecords().isEmpty(), "FlowLog deve registrar a rejeição");
        assertEquals(FlowAction.REJECT, flowLogger.getRecords().get(0).action());
    }

    // =========================================================================
    // 3. Leste-Oeste — mesmo host: i-app → i-db via deliverPacket
    // =========================================================================

    @Test
    @DisplayName("Leste-Oeste (mesmo host): pacote entregue localmente via deliverPacket")
    void eastWest_sameHost_deliveredLocally() {
        // Registra callback de egress para i-app (simula HostAgent.monitor() em RUNNING)
        vmmProvider.interceptEgress(INSTANCE_APP,
                pkt -> hostAgent.onEgressPacket(INSTANCE_APP, pkt));

        // Rastreia entrega em i-db
        List<VirtualPacket> received = new ArrayList<>();
        vmmProvider.interceptEgress(INSTANCE_DB, received::add);

        VirtualPacket packet = new VirtualPacket(ipApp, ipDb, "TCP", 54321, 5432, new byte[0]);
        vmmProvider.simulateEgress(INSTANCE_APP, packet);

        assertEquals(1, received.size(), "Pacote deve ser entregue localmente");
        assertEquals(ipDb, received.get(0).destinationIp());
        assertTrue(vxlanTransport.getSentEntries().isEmpty(),
                "Não deve usar VXLAN para destino no mesmo host");
    }

    // =========================================================================
    // 4. Leste-Oeste — host remoto: i-app → VxlanTransport
    // =========================================================================

    @Test
    @DisplayName("Leste-Oeste (host remoto): pacote encapsulado via VXLAN")
    void eastWest_remoteHost_sentViaVxlan() {
        String ipRemote = "10.0.1.50";
        mappingService.register(vni, ipRemote, REMOTE_HOST);
        attachmentRepo.save(new Attachment(
                "att-remote", "subnet-x", "vn-x", AZ,
                ipRemote, "aa:bb:cc:00:00:99", List.of("sg-1"), true,
                "i-remote", System.currentTimeMillis()));

        vmmProvider.interceptEgress(INSTANCE_APP,
                pkt -> hostAgent.onEgressPacket(INSTANCE_APP, pkt));

        VirtualPacket packet = new VirtualPacket(ipApp, ipRemote, "TCP", 54321, 443, new byte[0]);
        vmmProvider.simulateEgress(INSTANCE_APP, packet);

        List<InMemoryVxlanTransport.SentEntry> sent = vxlanTransport.getSentEntries();
        assertEquals(1, sent.size(), "Deve enviar exatamente 1 frame VXLAN");
        assertEquals(REMOTE_HOST, sent.get(0).destinationHostId());
        assertEquals(vni, sent.get(0).vni());
        assertEquals(ipRemote, sent.get(0).packet().destinationIp());
    }

    // =========================================================================
    // 5. Recepção VXLAN — VNI conhecido → entrega em i-db
    // =========================================================================

    @Test
    @DisplayName("receiveVxlan: VNI conhecido entrega pacote ao destino")
    void receiveVxlan_knownVni_deliveredToDb() {
        List<VirtualPacket> received = new ArrayList<>();
        vmmProvider.interceptEgress(INSTANCE_DB, received::add);

        VirtualPacket inbound = new VirtualPacket("10.0.1.50", ipDb, "TCP", 12345, 5432, new byte[0]);
        hostAgent.receiveVxlan(vni, inbound);

        assertEquals(1, received.size(), "Pacote deve ser entregue via deliverPacket");
        assertEquals(ipDb, received.get(0).destinationIp());
        assertTrue(flowLogger.getRecords().isEmpty(), "Nenhum log de descarte para VNI conhecido");
    }

    // =========================================================================
    // 6. Recepção VXLAN — VNI desconhecido → descarte + FlowLog
    // =========================================================================

    @Test
    @DisplayName("receiveVxlan: VNI desconhecido descarta e registra FlowLog")
    void receiveVxlan_unknownVni_discardedAndLogged() {
        VirtualPacket inbound = new VirtualPacket("10.0.1.50", ipDb, "TCP", 12345, 5432, new byte[0]);
        hostAgent.receiveVxlan(9999, inbound);

        assertFalse(flowLogger.getRecords().isEmpty(),
                "VNI desconhecido deve gerar FlowLog de descarte");
        assertEquals(FlowAction.REJECT, flowLogger.getRecords().get(0).action());
    }

    // =========================================================================
    // 7. Métricas registradas em ambos os caminhos
    // =========================================================================

    @Test
    @DisplayName("Métricas: gateway.processed e eastwest.processed são registradas")
    void metrics_bothPathsRecorded() {
        // Norte-Sul
        gateway.handle(new GatewayRequest(
                "GET", "/app",
                Map.of("X-Forwarded-For", "1.2.3.4"),
                new byte[0]));

        assertTrue(metricsCollector.getGoldenSignals("vpc.enforcement.gateway.processed").isPresent(),
                "Métrica gateway.processed deve ser registrada");

        // Leste-Oeste
        vmmProvider.interceptEgress(INSTANCE_APP,
                pkt -> hostAgent.onEgressPacket(INSTANCE_APP, pkt));
        vmmProvider.simulateEgress(INSTANCE_APP,
                new VirtualPacket(ipApp, ipDb, "TCP", 1234, 80, new byte[0]));

        assertTrue(metricsCollector.getGoldenSignals("vpc.enforcement.eastwest.processed").isPresent(),
                "Métrica eastwest.processed deve ser registrada");
    }
}

package com.mycloud.web;

import com.mycloud.compute.ComputeServiceConfig;
import com.mycloud.compute.ComputeServiceContext;
import com.mycloud.compute.ComputeServiceFactory;
import com.mycloud.compute.api.ComputeAPI;
import com.mycloud.compute.vmm.VMMProviderFactory;
import com.mycloud.gateway.routing.RouteTable;
import com.mycloud.observability.SLOConfig;
import com.mycloud.service.DataPlane;
import com.mycloud.service.DataPlaneContext;
import com.mycloud.service.DataPlaneFactory;
import com.mycloud.storage.StorageServiceConfig;
import com.mycloud.storage.StorageServiceContext;
import com.mycloud.storage.StorageServiceFactory;
import com.mycloud.web.handlers.ComputeHandler;
import com.mycloud.web.handlers.GatewayHandler;
import com.mycloud.web.handlers.HealthHandler;
import com.mycloud.web.handlers.IAMHandler;
import com.mycloud.web.handlers.LockHandler;
import com.mycloud.web.handlers.MetricsHandler;
import com.mycloud.web.handlers.RateLimitHandler;
import com.mycloud.web.handlers.SLOHandler;
import com.mycloud.web.handlers.ServiceDiscoveryHandler;
import com.mycloud.web.handlers.StorageHandler;
import com.mycloud.web.handlers.VpcHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.logging.Logger;

/**
 * Entry point for the DataPlane HTTP server.
 *
 * <p>Initializes the {@link DataPlane} via {@link DataPlaneFactory#createContext()},
 * creates an {@link HttpServer} on the configured port, registers all handlers via a
 * {@link RouteDispatcher}, and manages graceful shutdown.
 *
 * <p>Requirements: 1.1, 1.2, 1.7
 */
public final class DataPlaneHttpServer {

    private static final Logger LOGGER = Logger.getLogger(DataPlaneHttpServer.class.getName());
    private static final int DEFAULT_PORT = 8080;
    private static final int THREAD_POOL_SIZE = 10;
    private static final int SHUTDOWN_DELAY_SECONDS = 5;

    private final HttpServer server;
    private final DataPlane dataPlane;

    /**
     * Creates and configures the HTTP server on the given port.
     *
     * @param port TCP port to listen on
     * @throws IOException if the server socket cannot be opened
     */
    public DataPlaneHttpServer(int port) throws IOException {
        DataPlaneContext ctx = DataPlaneFactory.createContext();
        this.dataPlane = ctx.dataPlane();

        List<SLOHandler.SLOEntry> sloEntries = List.of(
                new SLOHandler.SLOEntry("payment-service",
                        new SLOConfig("latency.p95", 10.0, 60_000L)),
                new SLOHandler.SLOEntry("user-service",
                        new SLOConfig("errors.rate", 0.01, 60_000L))
        );

        RouteDispatcher dispatcher = new RouteDispatcher();
        dispatcher.register("/api/health",      new HealthHandler(dataPlane));
        dispatcher.register("/api/services",    new ServiceDiscoveryHandler(dataPlane));
        dispatcher.register("/api/metrics",     new MetricsHandler(dataPlane, ctx.metricsRepository()));
        dispatcher.register("/api/slos",        new SLOHandler(dataPlane, sloEntries));
        dispatcher.register("/api/iam",         new IAMHandler(dataPlane, ctx.policyRepository()));
        dispatcher.register("/api/ratelimit",   new RateLimitHandler(dataPlane, ctx.tierConfigs()));
        dispatcher.register("/api/locks",       new LockHandler(dataPlane, ctx.lockRepository()));
        dispatcher.register("/api/gateway",     new GatewayHandler(dataPlane, ctx.routeConfigRepository()));

        try {
            RouteTable routeTable = new RouteTable(ctx.routeConfigRepository());
            StorageServiceContext storageCtx = StorageServiceFactory.create(new StorageServiceConfig(
                    dataPlane.getLockManager(),
                    dataPlane.getServiceRegistry(),
                    null,
                    dataPlane.getMetricsCollector(),
                    null,
                    routeTable
            ));
            dispatcher.register("/api/storage", new StorageHandler(storageCtx));
            LOGGER.info("StorageHandler registered at /api/storage");
        } catch (Exception e) {
            LOGGER.severe("Failed to initialize StorageService — /api/storage will not be available: " + e);
            e.printStackTrace(System.err);
        }

        try {
            VMMProviderFactory vmmFactory;
            try {
                new com.mycloud.compute.vmm.ContainerVMMProviderFactory().createProvider();
                vmmFactory = new com.mycloud.compute.vmm.ContainerVMMProviderFactory();
            } catch (com.mycloud.compute.vmm.VMMException e) {
                LOGGER.warning("finch unavailable for compute — using MockVMMProviderFactory: " + e.getMessage());
                vmmFactory = new com.mycloud.compute.vmm.MockVMMProviderFactory();
            }
            final VMMProviderFactory finalVmmFactory = vmmFactory;
            ComputeServiceConfig computeConfig = new ComputeServiceConfig(
                    dataPlane.getLockManager(),
                    dataPlane.getServiceRegistry(),
                    dataPlane.getLoadBalancer(),
                    null,
                    dataPlane.getMetricsCollector(),
                    null,
                    () -> finalVmmFactory,
                    true);
            ComputeServiceContext computeCtx = ComputeServiceFactory.create(computeConfig);
            ComputeAPI computeAPI = computeCtx.computeAPI();
            dispatcher.register("/api/compute", new ComputeHandler(computeAPI));
            LOGGER.info("ComputeHandler registered at /api/compute");
        } catch (Exception e) {
            LOGGER.severe("Failed to initialize ComputeService — /api/compute will not be available: " + e);
            e.printStackTrace(System.err);
        }

        // ── DynamoDB Handler ─────────────────────────────────────────────────
        try {
            // StorageNodeManagerFacade that reports the 3 finch container storage nodes
            com.mycloud.dynamodb.storage.StorageNodeManagerFacade containerSnm =
                    new com.mycloud.dynamodb.storage.StorageNodeManagerFacade() {
                        private final java.util.Map<String, com.mycloud.dynamodb.storage.StorageNodeInfo> nodes =
                                java.util.Map.of(
                                    "sn-az1-001", new com.mycloud.dynamodb.storage.StorageNodeInfo(
                                            "sn-az1-001", "az-1", "storage-node-1", 9090,
                                            com.mycloud.dynamodb.model.NodeHealth.HEALTHY),
                                    "sn-az2-001", new com.mycloud.dynamodb.storage.StorageNodeInfo(
                                            "sn-az2-001", "az-2", "storage-node-2", 9090,
                                            com.mycloud.dynamodb.model.NodeHealth.HEALTHY),
                                    "sn-az3-001", new com.mycloud.dynamodb.storage.StorageNodeInfo(
                                            "sn-az3-001", "az-3", "storage-node-3", 9090,
                                            com.mycloud.dynamodb.model.NodeHealth.HEALTHY)
                                );
                        @Override
                        public java.util.Map<String, com.mycloud.dynamodb.storage.StorageNodeInfo> getNodes() {
                            return nodes;
                        }
                        @Override
                        public com.mycloud.dynamodb.model.StorageNodeStatus healthCheck(String nodeId) {
                            com.mycloud.dynamodb.storage.StorageNodeInfo info = nodes.get(nodeId);
                            if (info == null) {
                                return new com.mycloud.dynamodb.model.StorageNodeStatus(
                                        nodeId, "unknown", com.mycloud.dynamodb.model.NodeHealth.UNHEALTHY, 0, 0, 0, 0);
                            }
                            // Try to reach the actual gRPC storage node for real status
                            try {
                                var config = com.mycloud.dynamodb.storage.StorageNodeConfig.builder()
                                        .nodeId(nodeId).host(info.getHost()).port(info.getPort())
                                        .availabilityZone(info.getAvailabilityZone()).build();
                                var adapter = new com.mycloud.dynamodb.storage.GrpcStorageNodeAdapter(config);
                                return adapter.getStatus();
                            } catch (Exception e) {
                                return new com.mycloud.dynamodb.model.StorageNodeStatus(
                                        nodeId, info.getAvailabilityZone(),
                                        com.mycloud.dynamodb.model.NodeHealth.UNHEALTHY, 0, 0, 0, 0);
                            }
                        }
                        @Override
                        public com.mycloud.dynamodb.storage.StorageNodeInfo replaceUnhealthyNode(String nodeId) {
                            throw new UnsupportedOperationException("Cannot replace container nodes");
                        }
                    };
            // Create a minimal PEP for DynamoDB (allow-all for web console)
            com.mycloud.security.iam.PolicyDecisionPoint dynamoPdp =
                    new com.mycloud.security.iam.PolicyDecisionPoint(ctx.policyRepository());
            com.mycloud.security.iam.PolicyEnforcementPoint dynamoPep =
                    new com.mycloud.security.iam.PolicyEnforcementPoint(dynamoPdp);
            com.mycloud.dynamodb.DynamoDBServiceConfig dynamoConfig = new com.mycloud.dynamodb.DynamoDBServiceConfig(
                    dataPlane.getLockManager(),
                    dataPlane.getServiceRegistry(),
                    dynamoPep,
                    dataPlane.getMetricsCollector(),
                    null,
                    containerSnm);
            com.mycloud.dynamodb.DynamoDBServiceContext dynamoCtx = com.mycloud.dynamodb.DynamoDBServiceFactory.create(dynamoConfig);
            dispatcher.register("/api/dynamodb", new com.mycloud.web.handlers.DynamoDBHandler(
                    dynamoCtx.tableManager(),
                    dynamoCtx.tableRepository(),
                    dynamoCtx.itemOperationService(),
                    dynamoCtx.indexManager(),
                    containerSnm));
            LOGGER.info("DynamoDBHandler registered at /api/dynamodb");
        } catch (Exception e) {
            LOGGER.severe("Failed to initialize DynamoDBService — /api/dynamodb will not be available: " + e);
            e.printStackTrace(System.err);
        }

        // ── VPC Handler ──────────────────────────────────────────────────────
        try {
            com.mycloud.service.VpcDevContext vpcCtx2 = ctx.vpcDevContext();
            if (vpcCtx2 != null) {
                dispatcher.register("/api/vpc", new VpcHandler(
                        vpcCtx2.vpcService(),
                        vpcCtx2.virtualNetworkRepository(),
                        vpcCtx2.subnetRepository(),
                        vpcCtx2.securityGroupRepository(),
                        vpcCtx2.attachmentRepository(),
                        vpcCtx2.routeDomainRepository()));
                LOGGER.info("VpcHandler registered at /api/vpc");
            }
        } catch (Exception e) {
            LOGGER.severe("Failed to initialize VpcHandler — /api/vpc will not be available: " + e);
            e.printStackTrace(System.err);
        }

        this.server = HttpServer.create(new InetSocketAddress(port), 0);
        this.server.createContext("/api/", dispatcher);

        // Handler para rotas VPC criadas pelo VpcDevSeedService (/app, /db, etc.)
        // Usa o gateway sem auth para que o Postman possa testar sem token
        com.mycloud.gateway.routing.APIGateway vpcDevGateway = ctx.vpcDevGateway();
        this.server.createContext("/", exchange -> {
            String path = exchange.getRequestURI().getPath();
            if (path.startsWith("/api/")) {
                exchange.sendResponseHeaders(404, -1);
                return;
            }
            java.util.Map<String, String> headers = new java.util.HashMap<>();
            exchange.getRequestHeaders().forEach((k, v) -> headers.put(k, v.get(0)));
            com.mycloud.gateway.core.GatewayRequest req =
                    new com.mycloud.gateway.core.GatewayRequest(
                            exchange.getRequestMethod(), path, headers,
                            exchange.getRequestBody().readAllBytes());
            com.mycloud.gateway.core.GatewayResponse resp = vpcDevGateway.handle(req);
            byte[] body = resp.getBody();
            exchange.sendResponseHeaders(resp.getStatusCode(), body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                try (var os = exchange.getResponseBody()) { os.write(body); }
            }
        });

        this.server.setExecutor(Executors.newFixedThreadPool(THREAD_POOL_SIZE));
    }

    /** Starts the HTTP server and registers a JVM shutdown hook for graceful stop. */
    public void start() {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            LOGGER.info("Shutdown signal received — stopping server...");
            stop();
        }));
        server.start();
        LOGGER.info("DataPlane HTTP server started on port " + server.getAddress().getPort());
    }

    /** Stops the HTTP server, waiting up to {@value #SHUTDOWN_DELAY_SECONDS} seconds. */
    public void stop() {
        server.stop(SHUTDOWN_DELAY_SECONDS);
        LOGGER.info("DataPlane HTTP server stopped.");
    }

    /** Returns the actual port the server is listening on (useful when port 0 is used). */
    public int getPort() {
        return server.getAddress().getPort();
    }

    /**
     * Application entry point.
     *
     * @param args optional: first argument overrides the default port (8080)
     */
    public static void main(String[] args) throws IOException {
        int port = DEFAULT_PORT;
        if (args.length > 0) {
            try {
                port = Integer.parseInt(args[0]);
            } catch (NumberFormatException e) {
                LOGGER.warning("Invalid port argument '" + args[0] + "', using default " + DEFAULT_PORT);
            }
        }
        new DataPlaneHttpServer(port).start();
    }
}

package com.mycloud.dynamodb;

import com.mycloud.dynamodb.admission.GlobalAdmissionControl;
import com.mycloud.dynamodb.admin.AutoAdmin;
import com.mycloud.dynamodb.cdc.CDCPipeline;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.index.IndexManager;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metering.MeteringService;
import com.mycloud.dynamodb.model.StreamViewType;
import com.mycloud.dynamodb.observability.DynamoDBMetrics;
import com.mycloud.dynamodb.operation.ItemOperationService;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.pipeline.ReadPipeline;
import com.mycloud.dynamodb.pipeline.WritePipeline;
import com.mycloud.dynamodb.repository.InMemoryPartitionRepository;
import com.mycloud.dynamodb.repository.InMemoryReplicationGroupRepository;
import com.mycloud.dynamodb.repository.InMemoryStreamRepository;
import com.mycloud.dynamodb.repository.InMemoryTableRepository;
import com.mycloud.dynamodb.repository.InMemoryTransactionRepository;
import com.mycloud.dynamodb.routing.DynamoDBAdmissionFilter;
import com.mycloud.dynamodb.routing.RequestRouter;
import com.mycloud.dynamodb.stream.StreamManager;
import com.mycloud.dynamodb.table.TableManager;
import com.mycloud.dynamodb.transaction.TransactionCoordinator;

import java.util.Collections;
import java.util.Objects;

/**
 * Assembles and wires all DynamoDB module components from a {@link DynamoDBServiceConfig}.
 *
 * <h2>Wiring order</h2>
 * <ol>
 *   <li>Repositories (InMemory)</li>
 *   <li>MetadataService</li>
 *   <li>LeaderElectionService</li>
 *   <li>GlobalAdmissionControl</li>
 *   <li>WritePipeline / ReadPipeline</li>
 *   <li>ItemOperationService</li>
 *   <li>CDCPipeline → StreamManager, IndexManager, MeteringService</li>
 *   <li>TableManager</li>
 *   <li>AutoAdmin</li>
 *   <li>TransactionCoordinator</li>
 *   <li>RequestRouter</li>
 *   <li>DynamoDBAdmissionFilter (registers with API Gateway FilterChain)</li>
 * </ol>
 *
 * Requirements: 1.9, 2.10, NF-4.1
 */
public class DynamoDBServiceFactory {

    private DynamoDBServiceFactory() {}

    /**
     * Creates a fully wired {@link DynamoDBServiceContext} from the given config.
     *
     * @param config infrastructure dependencies; must not be null
     * @return the assembled context
     */
    public static DynamoDBServiceContext create(DynamoDBServiceConfig config) {
        Objects.requireNonNull(config, "config must not be null");

        // ── 1. Repositories ───────────────────────────────────────────────────
        var tableRepository          = new InMemoryTableRepository();
        var partitionRepository      = new InMemoryPartitionRepository();
        var replicationGroupRepo     = new InMemoryReplicationGroupRepository();
        var streamRepository         = new InMemoryStreamRepository();
        var transactionRepository    = new InMemoryTransactionRepository();

        // ── 2. MetadataService ────────────────────────────────────────────────
        var metadataService = new MetadataService(config.serviceRegistry());

        // ── 3. LeaderElectionService ──────────────────────────────────────────
        var leaderElectionService = new LeaderElectionService(
                replicationGroupRepo,
                config.lockManager(),
                metadataService);

        // ── 4. GlobalAdmissionControl ─────────────────────────────────────────
        var gac = new GlobalAdmissionControl(config.metricsCollector());

        // ── 5. Pipelines ──────────────────────────────────────────────────────
        var writePipeline = new WritePipeline();
        var readPipeline  = new ReadPipeline(leaderElectionService);

        // ── 6. CDC pipeline, IndexManager, and ItemOperationService ──────────
        // Uses a default single-partition context; multi-partition routing is
        // handled by RequestRouter which delegates per-operation to ItemOperationService.
        var mockReplica1 = new com.mycloud.dynamodb.storage.MockStorageNodeAdapter("mock-sn-1", "az-1");
        var mockReplica2 = new com.mycloud.dynamodb.storage.MockStorageNodeAdapter("mock-sn-2", "az-2");
        var mockReplica3 = new com.mycloud.dynamodb.storage.MockStorageNodeAdapter("mock-sn-3", "az-3");
        var defaultPartitionContext = new PartitionContext(
                "default-partition", "default-rg", "mock-sn-1",
                java.util.List.of(mockReplica1, mockReplica2, mockReplica3));

        var cdcPipeline = new CDCPipeline();
        var streamManager = new StreamManager(streamRepository, StreamViewType.NEW_AND_OLD_IMAGES);
        var indexManager = new IndexManager(writePipeline, readPipeline, defaultPartitionContext);
        var meteringService = new MeteringService();

        // Register CDC consumers: StreamManager, IndexManager, MeteringService
        cdcPipeline.registerConsumer(streamManager);
        cdcPipeline.registerConsumer(indexManager);
        cdcPipeline.registerConsumer(meteringService);

        // Register CDC pipeline with WritePipeline so it receives committed writes
        writePipeline.registerCDCConsumer(cdcPipeline);

        // IndexManager is injected so LSI/GSI queries are routed correctly
        var itemOperationService = new ItemOperationService(
                writePipeline, readPipeline, defaultPartitionContext, indexManager);

        // ── 8. TableManager ───────────────────────────────────────────────────
        var tableManager = new TableManager(
                tableRepository,
                partitionRepository,
                replicationGroupRepo,
                metadataService,
                indexManager);

        // ── 9. AutoAdmin ──────────────────────────────────────────────────────
        var autoAdmin = new AutoAdmin(
                partitionRepository,
                replicationGroupRepo,
                metadataService,
                config.storageNodeManager(),
                config.metricsCollector());

        // ── 10. TransactionCoordinator ────────────────────────────────────────
        var transactionCoordinator = new TransactionCoordinator(
                transactionRepository,
                writePipeline,
                itemOperationService);

        // ── 11. RequestRouter ─────────────────────────────────────────────────
        var requestRouter = new RequestRouter(
                metadataService,
                gac,
                itemOperationService,
                config.pep());

        // ── 12. DynamoDBAdmissionFilter (API Gateway integration) ─────────────
        var admissionFilter = new DynamoDBAdmissionFilter(gac);

        // ── 13. Observability metrics ─────────────────────────────────────────
        // DynamoDBMetrics wraps the MetricsCollector with DynamoDB-specific helpers.
        @SuppressWarnings("unused")
        DynamoDBMetrics dynamoDBMetrics = new DynamoDBMetrics(config.metricsCollector());

        return new DynamoDBServiceContext(
                tableManager,
                metadataService,
                writePipeline,
                readPipeline,
                itemOperationService,
                indexManager,
                cdcPipeline,
                streamManager,
                autoAdmin,
                transactionCoordinator,
                requestRouter,
                gac,
                leaderElectionService,
                meteringService,
                admissionFilter,
                replicationGroupRepo,
                tableRepository);
    }
}

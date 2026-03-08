package com.mycloud.dynamodb;

import com.mycloud.dynamodb.admission.GlobalAdmissionControl;
import com.mycloud.dynamodb.admin.AutoAdmin;
import com.mycloud.dynamodb.cdc.CDCPipeline;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.index.IndexManager;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metering.MeteringService;
import com.mycloud.dynamodb.operation.ItemOperationService;
import com.mycloud.dynamodb.pipeline.ReadPipeline;
import com.mycloud.dynamodb.pipeline.WritePipeline;
import com.mycloud.dynamodb.repository.ReplicationGroupRepository;
import com.mycloud.dynamodb.routing.DynamoDBAdmissionFilter;
import com.mycloud.dynamodb.routing.RequestRouter;
import com.mycloud.dynamodb.stream.StreamManager;
import com.mycloud.dynamodb.table.TableManager;
import com.mycloud.dynamodb.transaction.TransactionCoordinator;

/**
 * Holds all wired DynamoDB service components created by {@link DynamoDBServiceFactory}.
 *
 * <p>Analogous to {@code ComputeServiceContext} — a single handle to the fully
 * assembled module that callers can use to access any component.
 *
 * Requirements: 1.9, 2.10, NF-4.1
 */
public record DynamoDBServiceContext(
        TableManager tableManager,
        MetadataService metadataService,
        WritePipeline writePipeline,
        ReadPipeline readPipeline,
        ItemOperationService itemOperationService,
        IndexManager indexManager,
        CDCPipeline cdcPipeline,
        StreamManager streamManager,
        AutoAdmin autoAdmin,
        TransactionCoordinator transactionCoordinator,
        RequestRouter requestRouter,
        GlobalAdmissionControl globalAdmissionControl,
        LeaderElectionService leaderElectionService,
        MeteringService meteringService,
        DynamoDBAdmissionFilter admissionFilter,
        ReplicationGroupRepository replicationGroupRepository,
        com.mycloud.dynamodb.repository.TableRepository tableRepository
) {}

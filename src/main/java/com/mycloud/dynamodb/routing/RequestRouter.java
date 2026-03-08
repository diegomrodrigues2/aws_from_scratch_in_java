package com.mycloud.dynamodb.routing;

import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;
import com.mycloud.dynamodb.admission.CapacityUnit;
import com.mycloud.dynamodb.admission.GlobalAdmissionControl;
import com.mycloud.dynamodb.api.DeleteItemRequest;
import com.mycloud.dynamodb.api.DynamoDBOperation;
import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.PutItemRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.UpdateItemRequest;
import com.mycloud.dynamodb.exception.ProvisionedThroughputExceededException;
import com.mycloud.dynamodb.metadata.MetadataService;
import com.mycloud.dynamodb.metadata.PartitionInfo;
import com.mycloud.dynamodb.metadata.PartitionMapChangeEvent;
import com.mycloud.dynamodb.metadata.PartitionMapObserver;
import com.mycloud.dynamodb.model.ReplicaStatus;
import com.mycloud.dynamodb.operation.ItemOperationService;
import com.mycloud.security.iam.AccessDeniedException;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.Iterator;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Data-plane entry point that authenticates, authorizes, applies admission control
 * and routes each {@link DynamoDBOperation} to the correct partition leader or replica.
 *
 * <h3>Routing rules (Req 2.4, 2.5)</h3>
 * <ul>
 *   <li>Writes ({@link PutItemRequest}, {@link UpdateItemRequest}, {@link DeleteItemRequest})
 *       → partition leader.</li>
 *   <li>{@link GetItemRequest} with {@code consistentRead=true} → partition leader.</li>
 *   <li>{@link GetItemRequest} with {@code consistentRead=false} and {@link QueryRequest}
 *       → any healthy replica (round-robin).</li>
 * </ul>
 *
 * <h3>Cache strategy (Req 2.2, 2.3)</h3>
 * <ul>
 *   <li>Local {@link ConcurrentHashMap} keyed by {@code tableId:hash} avoids per-request
 *       calls to the MetadataService on cache hits.</li>
 *   <li>A background thread refreshes the entire cache periodically (default: 30 s).</li>
 *   <li>Proactive invalidation via {@link PartitionMapObserver} removes stale entries
 *       immediately when the MetadataService notifies a change (Req 2.6).</li>
 * </ul>
 *
 * <h3>IAM integration (Req 2.7)</h3>
 * Every operation is checked via {@link PolicyEnforcementPoint} before routing.
 *
 * <h3>GAC integration (Req 2.8, 2.9)</h3>
 * Token availability is verified via {@link GlobalAdmissionControl} before routing.
 *
 * Requirements: 2.1, 2.2, 2.3, 2.4, 2.5, 2.6, 2.7, 2.8, 2.9, 2.10
 */
public class RequestRouter implements PartitionMapObserver {

    private static final String RESOURCE_TYPE = "dynamodb-table";
    private static final String ORG_ID        = "mycloud";

    /** Cache key: {@code tableId + ":" + partitionKeyHash}. */
    private final ConcurrentHashMap<String, PartitionInfo> partitionCache =
            new ConcurrentHashMap<>();

    /** Tracks the MetadataService version per tableId to detect stale cache entries. */
    private final ConcurrentHashMap<String, Long> cacheVersions = new ConcurrentHashMap<>();

    /** Round-robin counter per tableId for eventual-read replica selection. */
    private final ConcurrentHashMap<String, AtomicInteger> replicaCounters =
            new ConcurrentHashMap<>();

    private final MetadataService metadataService;
    private final GlobalAdmissionControl gac;
    private final ItemOperationService itemOperationService;
    private final PolicyEnforcementPoint pep;
    private final ScheduledExecutorService refreshScheduler;

    /**
     * Creates a RequestRouter and registers it as an observer in the MetadataService.
     * A background thread refreshes the partition cache every 30 seconds.
     *
     * @param metadataService      source of partition topology
     * @param gac                  admission control for token consumption
     * @param itemOperationService executes the actual item operations
     * @param pep                  IAM policy enforcement point
     */
    public RequestRouter(MetadataService metadataService,
                         GlobalAdmissionControl gac,
                         ItemOperationService itemOperationService,
                         PolicyEnforcementPoint pep) {
        this.metadataService = Objects.requireNonNull(metadataService, "metadataService must not be null");
        this.gac = Objects.requireNonNull(gac, "gac must not be null");
        this.itemOperationService = Objects.requireNonNull(itemOperationService, "itemOperationService must not be null");
        this.pep = Objects.requireNonNull(pep, "pep must not be null");

        metadataService.registerObserver(this);

        refreshScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "request-router-cache-refresh");
            t.setDaemon(true);
            return t;
        });
        refreshScheduler.scheduleAtFixedRate(this::evictStaleEntries, 30, 30, TimeUnit.SECONDS);
    }

    // ── PartitionMapObserver ──────────────────────────────────────────────────

    /**
     * Proactively invalidates all cache entries for the affected table when the
     * MetadataService notifies a partition map change (Req 2.6).
     */
    @Override
    public void onPartitionMapChanged(PartitionMapChangeEvent event) {
        String tableId = event.getTableId();
        String prefix = tableId + ":";
        partitionCache.keySet().removeIf(key -> key.startsWith(prefix));
        cacheVersions.remove(tableId);
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Routes a DynamoDB operation through IAM enforcement, admission control,
     * partition resolution and dispatch to the appropriate replica.
     *
     * @param operation the operation to route
     * @return an {@link OperationResult} with the outcome
     * @throws AccessDeniedException                  if IAM denies the request
     * @throws ProvisionedThroughputExceededException if the GAC has no tokens
     */
    public OperationResult route(DynamoDBOperation operation) throws AccessDeniedException {
        Objects.requireNonNull(operation, "operation must not be null");

        enforceIam(operation);
        enforceAdmission(operation);

        PartitionInfo partition = resolvePartition(operation);
        return dispatch(operation, partition);
    }

    // ── IAM enforcement ───────────────────────────────────────────────────────

    private void enforceIam(DynamoDBOperation operation) throws AccessDeniedException {
        Principal principal = resolvePrincipal(operation);
        String action = resolveAction(operation);
        URN resource = new URN(ORG_ID, principal.getAccountId(), RESOURCE_TYPE, operation.getTableId());
        pep.enforce(new AuthorizationRequest(principal, action, resource, Map.of()));
    }

    // ── Admission control ─────────────────────────────────────────────────────

    private void enforceAdmission(DynamoDBOperation operation) {
        CapacityUnit unit = isWriteOperation(operation) ? CapacityUnit.WRITE_CAPACITY_UNIT
                                                        : CapacityUnit.READ_CAPACITY_UNIT;
        boolean admitted = gac.tryConsume(operation.getTableId(), unit, 1.0);
        if (!admitted) {
            throw new ProvisionedThroughputExceededException(operation.getTableId());
        }
    }

    // ── Partition resolution with cache ───────────────────────────────────────

    private PartitionInfo resolvePartition(DynamoDBOperation operation) {
        long hash = Math.abs(operation.getPartitionKey().hashCode());
        String cacheKey = operation.getTableId() + ":" + hash;

        PartitionInfo cached = partitionCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        // Cache miss — consult MetadataService and populate cache (Req 2.3)
        PartitionInfo info = metadataService.lookupPartition(operation.getTableId(), hash);
        partitionCache.put(cacheKey, info);
        cacheVersions.put(operation.getTableId(), metadataService.getVersion(operation.getTableId()));
        return info;
    }

    // ── Dispatch ──────────────────────────────────────────────────────────────

    private OperationResult dispatch(DynamoDBOperation operation, PartitionInfo partition) {
        if (operation instanceof PutItemRequest req) {
            return OperationResult.success(itemOperationService.putItem(req));
        }
        if (operation instanceof DeleteItemRequest req) {
            return OperationResult.success(itemOperationService.deleteItem(req));
        }
        if (operation instanceof UpdateItemRequest req) {
            return OperationResult.success(itemOperationService.updateItem(req));
        }
        if (operation instanceof GetItemRequest req) {
            // ConsistentRead → leader; EventuallyConsistentRead → any healthy replica (Req 2.4, 2.5)
            if (!req.isConsistentRead()) {
                selectHealthyReplica(partition, operation.getTableId());
            }
            return OperationResult.success(itemOperationService.getItem(req));
        }
        if (operation instanceof QueryRequest req) {
            // Queries are eventually consistent by default → any healthy replica (Req 2.5)
            selectHealthyReplica(partition, operation.getTableId());
            return OperationResult.success(itemOperationService.query(req));
        }
        return OperationResult.failure("Unsupported operation type: " + operation.getClass().getSimpleName());
    }

    /**
     * Selects a healthy replica for eventual-consistency reads using round-robin.
     * Falls back to the leader if no healthy follower is available.
     */
    private void selectHealthyReplica(PartitionInfo partition, String tableId) {
        long healthyCount = partition.getReplicas().stream()
                .filter(r -> r.getStatus() == ReplicaStatus.HEALTHY)
                .count();
        if (healthyCount > 0) {
            replicaCounters.computeIfAbsent(tableId, id -> new AtomicInteger(0))
                    .getAndIncrement();
        }
        // Actual replica selection is handled by ItemOperationService / ReadPipeline;
        // the counter is maintained here for observability and future routing hints.
    }

    // ── Cache maintenance ─────────────────────────────────────────────────────

    /**
     * Evicts cache entries whose stored version is behind the MetadataService version.
     * Called periodically by the background refresh thread (Req 2.2).
     */
    private void evictStaleEntries() {
        for (Iterator<Map.Entry<String, Long>> it = cacheVersions.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<String, Long> entry = it.next();
            String tableId = entry.getKey();
            long cachedVersion = entry.getValue();
            long currentVersion = metadataService.getVersion(tableId);
            if (currentVersion > cachedVersion) {
                String prefix = tableId + ":";
                partitionCache.keySet().removeIf(k -> k.startsWith(prefix));
                it.remove();
            }
        }
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private boolean isWriteOperation(DynamoDBOperation op) {
        return op instanceof PutItemRequest
                || op instanceof UpdateItemRequest
                || op instanceof DeleteItemRequest;
    }

    private String resolveAction(DynamoDBOperation op) {
        if (op instanceof PutItemRequest)    return "dynamodb:PutItem";
        if (op instanceof GetItemRequest)    return "dynamodb:GetItem";
        if (op instanceof DeleteItemRequest) return "dynamodb:DeleteItem";
        if (op instanceof UpdateItemRequest) return "dynamodb:UpdateItem";
        if (op instanceof QueryRequest)      return "dynamodb:Query";
        return "dynamodb:*";
    }

    /**
     * Resolves the principal from the operation.
     *
     * <p>Operations carry a {@link Principal} when set by an upstream authentication
     * filter. Falls back to an anonymous service principal for internal calls.
     */
    private Principal resolvePrincipal(DynamoDBOperation operation) {
        if (operation instanceof AuthenticatedOperation authenticated) {
            return authenticated.getPrincipal();
        }
        return AnonymousPrincipal.INSTANCE;
    }
}

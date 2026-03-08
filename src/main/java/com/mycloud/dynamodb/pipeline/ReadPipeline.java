package com.mycloud.dynamodb.pipeline;

import com.mycloud.dynamodb.api.GetItemRequest;
import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.consensus.LeaderElectionService;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.storage.ItemResult;
import com.mycloud.dynamodb.storage.SortKeyRange;
import com.mycloud.dynamodb.storage.StorageNodeAdapter;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

/**
 * Serves read operations with strong (ConsistentRead) and eventual consistency.
 *
 * <h2>Routing rules</h2>
 * <ul>
 *   <li><b>ConsistentRead=true</b>: always routed to the leader (first replica in
 *       {@link PartitionContext#getReplicas()}). The leader's lease is verified via
 *       {@link LeaderElectionService#isLeaseValid(String)} before serving; if the
 *       lease has expired the request is rejected and re-election is forced
 *       (Req 5.1, 5.3).</li>
 *   <li><b>ConsistentRead=false</b>: routed to any healthy replica using round-robin
 *       to distribute load (Req 5.2).</li>
 * </ul>
 *
 * <h2>Isolation</h2>
 * Only committed values are returned because the underlying {@link StorageNodeAdapter}
 * exposes only committed B-Tree state (Req 5.5).
 *
 * <h2>Projection</h2>
 * When a {@code ProjectionExpression} is present (comma-separated attribute names),
 * the response is filtered to include only the requested attributes (Req 5.6).
 *
 * <p>Satisfies Requirements 5.1, 5.2, 5.3, 5.4, 5.5, 5.6, 5.7.
 */
public class ReadPipeline {

    private final LeaderElectionService leaderElectionService;

    /** Round-robin counter for eventual-consistency replica selection. */
    private final AtomicInteger roundRobinCounter = new AtomicInteger(0);

    /**
     * @param leaderElectionService used to verify lease validity for ConsistentReads
     */
    public ReadPipeline(LeaderElectionService leaderElectionService) {
        this.leaderElectionService = Objects.requireNonNull(
                leaderElectionService, "leaderElectionService must not be null");
    }

    // ── Public API ────────────────────────────────────────────────────────────

    /**
     * Retrieves a single item by its primary key.
     *
     * @param request the GetItem request (consistency mode, projection, keys)
     * @param context the replication topology for the target partition
     * @return a {@link ReadResult} — either found with attributes or not-found
     * @throws ResourceNotFoundException if ConsistentRead is requested but the
     *                                   leader's lease has expired
     */
    public ReadResult getItem(GetItemRequest request, PartitionContext context) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(context, "context must not be null");

        StorageNodeAdapter adapter = selectAdapter(request.isConsistentRead(), context);

        String partitionKey = request.getPartitionKey();
        String sortKey = request.getSortKey();

        ItemResult result = adapter.getItem(partitionKey, sortKey);

        if (result == null) {
            return ReadResult.notFound(); // Req 5.7
        }

        Map<String, AttributeValue> attributes =
                applyProjection(result.getAttributes(), request.getProjectionExpression());

        return ReadResult.found(result.getPartitionKey(), result.getSortKey(), attributes);
    }

    /**
     * Executes a range query over items sharing the same partition key.
     *
     * <p>Items are returned ordered by SortKey ascending, as guaranteed by
     * {@link StorageNodeAdapter#rangeScan(String, SortKeyRange)} (Req 5.4).
     *
     * @param request the Query request (consistency mode, projection, key conditions)
     * @param context the replication topology for the target partition
     * @return a {@link QueryResult} with the matching items (possibly empty)
     * @throws ResourceNotFoundException if ConsistentRead is requested but the
     *                                   leader's lease has expired
     */
    public QueryResult query(QueryRequest request, PartitionContext context) {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(context, "context must not be null");

        StorageNodeAdapter adapter = selectAdapter(request.isConsistentRead(), context);

        String partitionKey = request.getPartitionKey();
        SortKeyRange range = buildSortKeyRange(request);

        List<ItemResult> rawItems = adapter.rangeScan(partitionKey, range);

        List<Map<String, AttributeValue>> items = rawItems.stream()
                .map(ir -> applyProjection(ir.getAttributes(), request.getProjectionExpression()))
                .collect(Collectors.toList());

        return new QueryResult(items, null);
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    /**
     * Selects the appropriate {@link StorageNodeAdapter} based on consistency mode.
     *
     * <p>For ConsistentRead: uses the leader (index 0) and verifies the lease.
     * For EventuallyConsistentRead: picks a replica via round-robin.
     */
    private StorageNodeAdapter selectAdapter(boolean consistentRead, PartitionContext context) {
        List<StorageNodeAdapter> replicas = context.getReplicas();

        if (consistentRead) {
            // Leader is always the first replica (Req 5.1)
            StorageNodeAdapter leader = replicas.get(0);

            // Verify lease before serving (Req 5.3)
            if (!leaderElectionService.isLeaseValid(context.getReplicationGroupId())) {
                throw new ResourceNotFoundException("Leader lease expired for group: "
                        + context.getReplicationGroupId());
            }

            return leader;
        }

        // Round-robin across all replicas for eventual consistency (Req 5.2)
        int index = Math.abs(roundRobinCounter.getAndIncrement() % replicas.size());
        return replicas.get(index);
    }

    /**
     * Builds a {@link SortKeyRange} from the query request.
     *
     * <p>The range is derived from the expression attribute values using the
     * conventional DynamoDB keys {@code :startKey} and {@code :endKey}.
     * If {@code :startKey} is absent, the partition key itself is used as the
     * lower bound so that all items in the partition are scanned.
     */
    private SortKeyRange buildSortKeyRange(QueryRequest request) {
        AttributeValue startAttr = request.getExpressionAttributeValues().get(":startKey");
        AttributeValue endAttr = request.getExpressionAttributeValues().get(":endKey");

        String startSortKey = startAttr != null
                ? String.valueOf(startAttr.getValue())
                : request.getPartitionKey();

        String endSortKey = endAttr != null
                ? String.valueOf(endAttr.getValue())
                : null;

        return new SortKeyRange(startSortKey, endSortKey);
    }

    /**
     * Filters the attribute map to only the keys listed in the projection expression.
     *
     * <p>If the expression is null or blank, the original map is returned unchanged
     * (Req 5.6).
     *
     * @param attributes          the full attribute map from storage
     * @param projectionExpression comma-separated attribute names, or null
     * @return the (possibly filtered) attribute map
     */
    private Map<String, AttributeValue> applyProjection(
            Map<String, AttributeValue> attributes, String projectionExpression) {

        if (projectionExpression == null || projectionExpression.isBlank()) {
            return attributes;
        }

        Set<String> requestedKeys = Arrays.stream(projectionExpression.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());

        Map<String, AttributeValue> projected = new LinkedHashMap<>();
        for (String key : requestedKeys) {
            if (attributes.containsKey(key)) {
                projected.put(key, attributes.get(key));
            }
        }
        return Collections.unmodifiableMap(projected);
    }
}

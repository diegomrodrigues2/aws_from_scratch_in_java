package com.mycloud.dynamodb.index;

import com.mycloud.dynamodb.api.QueryRequest;
import com.mycloud.dynamodb.api.QueryResult;
import com.mycloud.dynamodb.exception.ItemCollectionSizeLimitExceededException;
import com.mycloud.dynamodb.exception.ValidationException;
import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.WALEntry;
import com.mycloud.dynamodb.pipeline.CDCConsumer;
import com.mycloud.dynamodb.pipeline.PartitionContext;
import com.mycloud.dynamodb.pipeline.ReadPipeline;
import com.mycloud.dynamodb.pipeline.WritePipeline;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;

public class IndexManager implements CDCConsumer {

    static final int DEFAULT_MAX_LSI_PER_TABLE = 5;
    static final int DEFAULT_MAX_GSI_PER_TABLE = 20;
    static final long DEFAULT_ITEM_COLLECTION_SIZE_LIMIT_BYTES = 10L * 1024 * 1024 * 1024;

    private final WritePipeline writePipeline;
    private final ReadPipeline readPipeline;
    private final PartitionContext partitionContext;
    private final int maxLsiPerTable;
    private final int maxGsiPerTable;
    private final long itemCollectionSizeLimitBytes;

    /**
     * Stores the pk and sk attribute names for each table, so LSI projection
     * can include them even when they are absent from the item map.
     */
    record TableKeySchema(String pkAttrName, String skAttrName) {}

    private final ConcurrentHashMap<String, List<LSIDefinition>> lsiDefinitions =
            new ConcurrentHashMap<>();

    /** Maps tableId → key schema (pk/sk attribute names). */
    private final ConcurrentHashMap<String, TableKeySchema> tableKeySchemas =
            new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, TreeMap<String, Map<String, AttributeValue>>> lsiData =
            new ConcurrentHashMap<>();

    /**
     * Reverse-lookup: maps (tableId, indexName, pk, tableSk) → current lsiSkValue.
     * Used to remove the stale LSI entry on overwrite without reading from storage.
     * Key format: tableId#indexName#pk#tableSk
     */
    private final ConcurrentHashMap<String, String> lsiSkTracker = new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, List<GSIDefinition>> gsiDefinitions =
            new ConcurrentHashMap<>();

    private final ConcurrentHashMap<String, TreeMap<String, Map<String, AttributeValue>>> gsiData =
            new ConcurrentHashMap<>();

    /**
     * Reverse-lookup: maps (tableId#indexName#partitionKey#sortKey) → gsiPkValue.
     * Recorded on PUT so DELETE can locate the correct GSI store key without the item.
     */
    private final ConcurrentHashMap<String, String> gsiPkTracker = new ConcurrentHashMap<>();

    public IndexManager(WritePipeline writePipeline, ReadPipeline readPipeline,
                        PartitionContext partitionContext) {
        this(writePipeline, readPipeline, partitionContext,
                DEFAULT_MAX_LSI_PER_TABLE, DEFAULT_MAX_GSI_PER_TABLE,
                DEFAULT_ITEM_COLLECTION_SIZE_LIMIT_BYTES);
    }

    IndexManager(WritePipeline writePipeline, ReadPipeline readPipeline,
                 PartitionContext partitionContext,
                 int maxLsiPerTable, long itemCollectionSizeLimitBytes) {
        this(writePipeline, readPipeline, partitionContext,
                maxLsiPerTable, DEFAULT_MAX_GSI_PER_TABLE, itemCollectionSizeLimitBytes);
    }

    IndexManager(WritePipeline writePipeline, ReadPipeline readPipeline,
                 PartitionContext partitionContext,
                 int maxLsiPerTable, int maxGsiPerTable, long itemCollectionSizeLimitBytes) {
        this.writePipeline = writePipeline;
        this.readPipeline = readPipeline;
        this.partitionContext = partitionContext;
        this.maxLsiPerTable = maxLsiPerTable;
        this.maxGsiPerTable = maxGsiPerTable;
        this.itemCollectionSizeLimitBytes = itemCollectionSizeLimitBytes;
    }

    public void createLocalSecondaryIndex(String tableId, LSIDefinition definition) {
        createLocalSecondaryIndex(tableId, definition, null, null);
    }

    /**
     * Registers an LSI definition along with the table's pk/sk attribute names.
     * The key attribute names are needed for KEYS_ONLY projection when the item
     * map does not explicitly contain the pk attribute (integration path).
     */
    public void createLocalSecondaryIndex(String tableId, LSIDefinition definition,
                                          String pkAttrName, String skAttrName) {
        List<LSIDefinition> existing = lsiDefinitions.computeIfAbsent(tableId,
                id -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (existing) {
            if (existing.size() >= maxLsiPerTable) {
                throw new ValidationException(
                        "Table " + tableId + " already has the maximum of "
                                + maxLsiPerTable + " LSIs");
            }
            existing.add(definition);
        }
        if (pkAttrName != null) {
            tableKeySchemas.put(tableId, new TableKeySchema(pkAttrName, skAttrName));
        }
    }

    public List<LSIDefinition> getLsiDefinitions(String tableId) {
        List<LSIDefinition> defs = lsiDefinitions.get(tableId);
        if (defs == null) return Collections.emptyList();
        synchronized (defs) {
            return Collections.unmodifiableList(new ArrayList<>(defs));
        }
    }

    /**
     * Called directly by {@link com.mycloud.dynamodb.operation.ItemOperationService} after a
     * write is committed, to propagate changes to all registered GSIs for the table.
     * This mirrors the CDC path but is driven synchronously from the write path.
     */
    public void propagateToGsiForTable(String tableName, String partitionKey, String sortKey,
                                       Map<String, AttributeValue> item,
                                       com.mycloud.dynamodb.model.OperationType operationType) {
        List<GSIDefinition> defs = getGsiDefinitions(tableName);
        if (defs.isEmpty()) return;

        com.mycloud.dynamodb.model.WALEntry entry = new com.mycloud.dynamodb.model.WALEntry(
                0L, tableName, operationType, partitionKey, sortKey,
                item != null ? item : java.util.Collections.emptyMap(),
                System.currentTimeMillis(), "");

        for (GSIDefinition gsi : defs) {
            propagateToGSI(tableName, gsi, entry);
        }
    }

    /**
     * Called directly by {@link com.mycloud.dynamodb.operation.ItemOperationService} after a
     * write is committed, with the table name as the key. This avoids the CDC fan-out
     * ambiguity where the WALEntry partitionId doesn't map to a table name.
     */
    public void onItemChangedForTable(String tableName, String partitionKey, String sortKey,
                                      Map<String, AttributeValue> oldItem,
                                      Map<String, AttributeValue> newItem,
                                      com.mycloud.dynamodb.model.OperationType operationType) {
        List<LSIDefinition> defs = getLsiDefinitions(tableName);
        if (defs.isEmpty()) return;
        onItemChanged(new ItemChangeEvent(tableName, partitionKey, sortKey,
                oldItem, newItem, operationType));
    }

    public void onItemChanged(ItemChangeEvent event) {
        List<LSIDefinition> defs = getLsiDefinitions(event.getTableId());
        if (defs.isEmpty()) return;

        for (LSIDefinition lsi : defs) {
            String lsiSkName = lsi.getSortKey().getAttributeName();
            String storeKey = lsiStoreKey(event.getTableId(), lsi.getIndexName(),
                    event.getPartitionKey());
            TreeMap<String, Map<String, AttributeValue>> sortedEntries =
                    lsiData.computeIfAbsent(storeKey, k -> new TreeMap<>());

            // Tracker key uniquely identifies the base-table item within this LSI
            String trackerKey = lsiTrackerKey(event.getTableId(), lsi.getIndexName(),
                    event.getPartitionKey(), event.getSortKey());

            if (event.getOperationType() == OperationType.DELETE_ITEM) {
                // Remove via tracker (no need for oldItem in the event)
                String trackedLsiSk = lsiSkTracker.remove(trackerKey);
                if (trackedLsiSk != null) {
                    sortedEntries.remove(trackedLsiSk);
                } else if (event.getOldItem() != null) {
                    // Fallback: use oldItem if provided (unit-test path)
                    AttributeValue oldSk = event.getOldItem().get(lsiSkName);
                    if (oldSk != null) sortedEntries.remove(String.valueOf(oldSk.getValue()));
                }
                continue;
            }

            Map<String, AttributeValue> newItem = event.getNewItem();
            if (newItem == null) continue;

            // Remove stale LSI entry: check tracker first, then oldItem fallback
            String trackedLsiSk = lsiSkTracker.get(trackerKey);
            if (trackedLsiSk != null) {
                sortedEntries.remove(trackedLsiSk);
            } else if (event.getOldItem() != null) {
                AttributeValue oldSk = event.getOldItem().get(lsiSkName);
                if (oldSk != null) sortedEntries.remove(String.valueOf(oldSk.getValue()));
            }

            AttributeValue lsiSkValue = newItem.get(lsiSkName);
            if (lsiSkValue == null) continue;

            String pkAttrName = findAttrNameByValue(newItem, event.getPartitionKey());
            String skAttrName = findAttrNameByValue(newItem, event.getSortKey());

            // Fall back to stored key schema when pk/sk are not in the item map
            // (integration path: DynamoDBClient passes pk separately, not in item map)
            if (pkAttrName == null || skAttrName == null) {
                TableKeySchema schema = tableKeySchemas.get(event.getTableId());
                if (schema != null) {
                    if (pkAttrName == null) pkAttrName = schema.pkAttrName();
                    if (skAttrName == null) skAttrName = schema.skAttrName();
                }
            }

            Map<String, AttributeValue> projected = project(newItem, lsi,
                    pkAttrName, skAttrName, lsiSkName, event.getPartitionKey(), event.getSortKey());

            long estimatedSize = estimateCollectionSize(sortedEntries, projected);
            if (estimatedSize > itemCollectionSizeLimitBytes) {
                throw new ItemCollectionSizeLimitExceededException(event.getPartitionKey());
            }

            String lsiSkStr = String.valueOf(lsiSkValue.getValue());
            sortedEntries.put(lsiSkStr, projected);
            // Record the current LSI SK for this base-table item so future overwrites
            // can remove the stale entry without needing the old item
            lsiSkTracker.put(trackerKey, lsiSkStr);
        }
    }

    public QueryResult queryIndex(String tableId, String indexName, QueryRequest request) {
        String storeKey = lsiStoreKey(tableId, indexName, request.getPartitionKey());
        TreeMap<String, Map<String, AttributeValue>> sortedEntries = lsiData.get(storeKey);

        if (sortedEntries == null || sortedEntries.isEmpty()) {
            return new QueryResult(Collections.emptyList(), null);
        }

        AttributeValue skFilter = request.getExpressionAttributeValues().get(":lsiSk");
        List<Map<String, AttributeValue>> results;

        if (skFilter != null) {
            String skValue = String.valueOf(skFilter.getValue());
            Map<String, AttributeValue> entry = sortedEntries.get(skValue);
            results = entry != null ? List.of(entry) : Collections.emptyList();
        } else {
            results = new ArrayList<>(sortedEntries.values());
        }

        return new QueryResult(results, null);
    }

    // GSI public API

    public void createGlobalSecondaryIndex(String tableId, GSIDefinition definition) {
        List<GSIDefinition> existing = gsiDefinitions.computeIfAbsent(tableId,
                id -> Collections.synchronizedList(new ArrayList<>()));
        synchronized (existing) {
            if (existing.size() >= maxGsiPerTable) {
                throw new ValidationException(
                        "Table " + tableId + " already has the maximum of "
                                + maxGsiPerTable + " GSIs");
            }
            existing.add(definition);
        }
    }

    public List<GSIDefinition> getGsiDefinitions(String tableId) {
        List<GSIDefinition> defs = gsiDefinitions.get(tableId);
        if (defs == null) return Collections.emptyList();
        synchronized (defs) {
            return Collections.unmodifiableList(new ArrayList<>(defs));
        }
    }

    public QueryResult queryGSI(String tableId, String indexName, QueryRequest request) {
        if (request.isConsistentRead()) {
            throw new ValidationException(
                    "ConsistentRead is not supported on GSI '" + indexName + "'");
        }
        String storeKey = gsiStoreKey(tableId, indexName, request.getPartitionKey());
        TreeMap<String, Map<String, AttributeValue>> sortedEntries = gsiData.get(storeKey);
        if (sortedEntries == null || sortedEntries.isEmpty()) {
            return new QueryResult(Collections.emptyList(), null);
        }
        return new QueryResult(new ArrayList<>(sortedEntries.values()), null);
    }

    @Override
    public void onWriteCommitted(WALEntry entry, PartitionContext context) {
        // ── LSI propagation (synchronous, strong consistency) ─────────────────
        // Drive LSI updates via onItemChanged using the WALEntry's explicit keys.
        // The tracker inside onItemChanged handles stale-entry removal on overwrite.
        for (Map.Entry<String, List<LSIDefinition>> tableEntry : lsiDefinitions.entrySet()) {
            String tableId = tableEntry.getKey();
            List<LSIDefinition> defs;
            synchronized (tableEntry.getValue()) {
                defs = new ArrayList<>(tableEntry.getValue());
            }
            if (defs.isEmpty()) continue;

            Map<String, AttributeValue> newItem =
                    entry.getOperationType() == OperationType.DELETE_ITEM ? null : entry.getItem();

            ItemChangeEvent event = new ItemChangeEvent(
                    tableId,
                    entry.getPartitionKey(),
                    entry.getSortKey(),
                    null,       // oldItem not available post-apply; tracker handles stale removal
                    newItem,
                    entry.getOperationType());
            onItemChanged(event);
        }

        // ── GSI propagation (asynchronous CDC) ────────────────────────────────
        for (Map.Entry<String, List<GSIDefinition>> tableEntry : gsiDefinitions.entrySet()) {
            String tableId = tableEntry.getKey();
            List<GSIDefinition> defs;
            synchronized (tableEntry.getValue()) {
                defs = new ArrayList<>(tableEntry.getValue());
            }
            for (GSIDefinition gsi : defs) {
                propagateToGSI(tableId, gsi, entry);
            }
        }
    }

    // Private helpers

    private String lsiStoreKey(String tableId, String indexName, String partitionKey) {
        return tableId + "#" + indexName + "#" + partitionKey;
    }

    private String lsiTrackerKey(String tableId, String indexName,
                                  String partitionKey, String sortKey) {
        return tableId + "#" + indexName + "#" + partitionKey + "#" + (sortKey != null ? sortKey : "");
    }

    private String gsiStoreKey(String tableId, String indexName, String gsiPkValue) {
        return tableId + "#" + indexName + "#" + gsiPkValue;
    }

    private void propagateToGSI(String tableId, GSIDefinition gsi, WALEntry entry) {
        String gsiPkAttrName = gsi.getPartitionKey().getAttributeName();
        Map<String, AttributeValue> item = entry.getItem();
        String trackerKey = tableId + "#" + gsi.getIndexName()
                + "#" + entry.getPartitionKey()
                + "#" + (entry.getSortKey() != null ? entry.getSortKey() : "");
        String sortKey = entry.getSortKey() != null ? entry.getSortKey() : entry.getPartitionKey();

        if (entry.getOperationType() == OperationType.DELETE_ITEM) {
            // Use tracker to find the GSI store key without needing the item
            String trackedGsiPk = gsiPkTracker.remove(trackerKey);
            if (trackedGsiPk != null) {
                TreeMap<String, Map<String, AttributeValue>> entries =
                        gsiData.get(gsiStoreKey(tableId, gsi.getIndexName(), trackedGsiPk));
                if (entries != null) entries.remove(sortKey);
            }
            return;
        }

        AttributeValue gsiPkValue = item.get(gsiPkAttrName);
        if (gsiPkValue == null) return;

        String gsiPkStr = String.valueOf(gsiPkValue.getValue());
        String storeKey = gsiStoreKey(tableId, gsi.getIndexName(), gsiPkStr);
        TreeMap<String, Map<String, AttributeValue>> sortedEntries =
                gsiData.computeIfAbsent(storeKey, k -> new TreeMap<>());

        sortedEntries.put(sortKey, projectForGSI(item, gsi));
        gsiPkTracker.put(trackerKey, gsiPkStr);
    }

    private Map<String, AttributeValue> projectForGSI(Map<String, AttributeValue> item,
                                                        GSIDefinition gsi) {
        if (gsi.getProjectionType() == ProjectionType.ALL) {
            return new HashMap<>(item);
        }
        Map<String, AttributeValue> projected = new HashMap<>();
        String gsiPk = gsi.getPartitionKey().getAttributeName();
        if (item.containsKey(gsiPk)) projected.put(gsiPk, item.get(gsiPk));
        if (gsi.getSortKey() != null) {
            String gsiSk = gsi.getSortKey().getAttributeName();
            if (item.containsKey(gsiSk)) projected.put(gsiSk, item.get(gsiSk));
        }
        if (gsi.getProjectionType() == ProjectionType.INCLUDE) {
            for (String attr : gsi.getNonKeyAttributes()) {
                if (item.containsKey(attr)) projected.put(attr, item.get(attr));
            }
        }
        return projected;
    }

    private Map<String, AttributeValue> project(Map<String, AttributeValue> item,
                                                 LSIDefinition lsi,
                                                 String tablePkAttrName, String tableSkAttrName,
                                                 String lsiSkName,
                                                 String pkValue, String skValue) {
        if (lsi.getProjectionType() == ProjectionType.ALL) {
            Map<String, AttributeValue> full = new HashMap<>(item);
            // Inject pk/sk if known but absent (integration path)
            injectKeyIfAbsent(full, tablePkAttrName, pkValue);
            injectKeyIfAbsent(full, tableSkAttrName, skValue);
            return full;
        }
        Map<String, AttributeValue> projected = new HashMap<>();
        // pk: prefer from item map, fall back to injected value
        if (tablePkAttrName != null) {
            if (item.containsKey(tablePkAttrName)) {
                projected.put(tablePkAttrName, item.get(tablePkAttrName));
            } else if (pkValue != null) {
                projected.put(tablePkAttrName,
                        new AttributeValue(com.mycloud.dynamodb.model.AttributeType.STRING, pkValue));
            }
        }
        // sk: prefer from item map, fall back to injected value
        if (tableSkAttrName != null) {
            if (item.containsKey(tableSkAttrName)) {
                projected.put(tableSkAttrName, item.get(tableSkAttrName));
            } else if (skValue != null) {
                projected.put(tableSkAttrName,
                        new AttributeValue(com.mycloud.dynamodb.model.AttributeType.STRING, skValue));
            }
        }
        if (item.containsKey(lsiSkName)) projected.put(lsiSkName, item.get(lsiSkName));
        if (lsi.getProjectionType() == ProjectionType.INCLUDE) {
            for (String attr : lsi.getNonKeyAttributes()) {
                if (item.containsKey(attr)) projected.put(attr, item.get(attr));
            }
        }
        return projected;
    }

    private void injectKeyIfAbsent(Map<String, AttributeValue> item,
                                   String attrName, String value) {
        if (attrName != null && value != null && !item.containsKey(attrName)) {
            item.put(attrName, new AttributeValue(
                    com.mycloud.dynamodb.model.AttributeType.STRING, value));
        }
    }

    private long estimateCollectionSize(TreeMap<String, Map<String, AttributeValue>> existing,
                                        Map<String, AttributeValue> newEntry) {
        long total = 0;
        for (Map<String, AttributeValue> entry : existing.values()) total += estimateItemSize(entry);
        total += estimateItemSize(newEntry);
        return total;
    }

    private long estimateItemSize(Map<String, AttributeValue> item) {
        long size = 0;
        for (Map.Entry<String, AttributeValue> e : item.entrySet()) {
            size += e.getKey().length();
            size += String.valueOf(e.getValue().getValue()).length();
        }
        return size;
    }

    private String findAttrNameByValue(Map<String, AttributeValue> item, String value) {
        if (value == null) return null;
        for (Map.Entry<String, AttributeValue> e : item.entrySet()) {
            if (value.equals(String.valueOf(e.getValue().getValue()))) {
                return e.getKey();
            }
        }
        return null;
    }
}

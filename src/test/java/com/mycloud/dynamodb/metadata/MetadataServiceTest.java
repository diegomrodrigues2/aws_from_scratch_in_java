package com.mycloud.dynamodb.metadata;

import com.mycloud.discovery.ServiceRegistry;
import com.mycloud.discovery.repository.InMemoryServiceInstanceRepository;
import com.mycloud.dynamodb.exception.ResourceNotFoundException;
import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.PartitionStatus;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for MetadataService.
 * Requirements: 3.1, 3.3, 3.4, 3.5, 3.7
 */
class MetadataServiceTest {

    private MetadataService service;

    @BeforeEach
    void setUp() {
        // Stub ServiceRegistry — MetadataService logic doesn't depend on it for these tests
        ServiceRegistry registry = new ServiceRegistry(
                new InMemoryServiceInstanceRepository(), 30_000L);
        service = new MetadataService(registry);
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private PartitionInfo partition(String partitionId, String tableId, long start, long end) {
        return new PartitionInfo(
                partitionId, tableId,
                new KeyRange(start, end),
                "rg-" + partitionId, "leader-" + partitionId,
                List.of(),
                PartitionStatus.ACTIVE, 0L);
    }

    private PartitionInfo partitionWithLeader(String partitionId, String tableId,
                                               long start, long end, String leaderId) {
        return new PartitionInfo(
                partitionId, tableId,
                new KeyRange(start, end),
                "rg-" + partitionId, leaderId,
                List.of(),
                PartitionStatus.ACTIVE, 0L);
    }

    private void addPartition(String tableId, String partitionId, long start, long end) {
        PartitionInfo info = partition(partitionId, tableId, start, end);
        service.updatePartitionMap(tableId,
                new PartitionMapUpdate(partitionId, start, info, PartitionMapUpdate.UpdateType.ADD));
    }

    // ── Lookup tests ──────────────────────────────────────────────────────────

    @Test
    void lookupPartition_returnsCorrectPartition_forExactHash() {
        addPartition("table1", "p-0", 0L, 999L);

        PartitionInfo result = service.lookupPartition("table1", 0L);

        assertEquals("p-0", result.getPartitionId());
    }

    @Test
    void lookupPartition_usesFloorEntry_forHashBetweenBoundaries() {
        addPartition("table1", "p-0", 0L, 999L);
        addPartition("table1", "p-1000", 1000L, 1999L);

        PartitionInfo result = service.lookupPartition("table1", 500L);

        assertEquals("p-0", result.getPartitionId());
    }

    @Test
    void lookupPartition_returnsHigherBoundaryPartition() {
        addPartition("table1", "p-0", 0L, 999L);
        addPartition("table1", "p-1000", 1000L, 1999L);

        PartitionInfo result = service.lookupPartition("table1", 1000L);

        assertEquals("p-1000", result.getPartitionId());
    }

    @Test
    void lookupPartition_throwsResourceNotFoundException_forUnknownTable() {
        assertThrows(ResourceNotFoundException.class,
                () -> service.lookupPartition("nonexistent-table", 42L));
    }

    // ── Version increment tests ───────────────────────────────────────────────

    @Test
    void updatePartitionMap_add_incrementsVersion() {
        addPartition("table2", "p-0", 0L, 999L);

        assertEquals(1L, service.getVersion("table2"));
    }

    @Test
    void updatePartitionMap_multipleUpdates_incrementsVersionEachTime() {
        addPartition("table2", "p-0", 0L, 999L);
        addPartition("table2", "p-1000", 1000L, 1999L);
        addPartition("table2", "p-2000", 2000L, 2999L);

        assertEquals(3L, service.getVersion("table2"));
    }

    // ── Remove / update tests ─────────────────────────────────────────────────

    @Test
    void updatePartitionMap_remove_deletesPartition() {
        addPartition("table3", "p-0", 0L, 999L);

        service.updatePartitionMap("table3",
                new PartitionMapUpdate("p-0", 0L, null, PartitionMapUpdate.UpdateType.REMOVE));

        assertThrows(ResourceNotFoundException.class,
                () -> service.lookupPartition("table3", 0L));
    }

    @Test
    void updatePartitionMap_update_replacesPartition() {
        addPartition("table4", "p-0", 0L, 999L);

        PartitionInfo updated = partitionWithLeader("p-0", "table4", 0L, 999L, "new-leader");
        service.updatePartitionMap("table4",
                new PartitionMapUpdate("p-0", 0L, updated, PartitionMapUpdate.UpdateType.UPDATE));

        PartitionInfo result = service.lookupPartition("table4", 0L);
        assertEquals("new-leader", result.getLeaderId());
    }

    // ── Observer tests ────────────────────────────────────────────────────────

    @Test
    void registerObserver_notifiedOnUpdate() {
        List<String> notifiedTables = new ArrayList<>();
        service.registerObserver(event -> notifiedTables.add(event.getTableId()));

        addPartition("table5", "p-0", 0L, 999L);

        assertEquals(List.of("table5"), notifiedTables);
    }

    @Test
    void multipleObservers_allNotified() {
        List<String> calls1 = new ArrayList<>();
        List<String> calls2 = new ArrayList<>();
        service.registerObserver(event -> calls1.add(event.getTableId()));
        service.registerObserver(event -> calls2.add(event.getTableId()));

        addPartition("table6", "p-0", 0L, 999L);

        assertEquals(1, calls1.size());
        assertEquals(1, calls2.size());
    }

    // ── listPartitions tests ──────────────────────────────────────────────────

    @Test
    void listPartitions_returnsAllPartitionsOrdered() {
        addPartition("table7", "p-2000", 2000L, 2999L);
        addPartition("table7", "p-0", 0L, 999L);
        addPartition("table7", "p-1000", 1000L, 1999L);

        List<PartitionInfo> partitions = service.listPartitions("table7");

        assertEquals(3, partitions.size());
        assertEquals("p-0", partitions.get(0).getPartitionId());
        assertEquals("p-1000", partitions.get(1).getPartitionId());
        assertEquals("p-2000", partitions.get(2).getPartitionId());
    }
}

package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.NodeHealth;
import com.mycloud.dynamodb.model.StorageNodeStatus;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/**
 * Generates valid {@link StorageNodeStatus} objects for property-based tests.
 *
 * <p>Covers all three {@link NodeHealth} states. Disk/WAL sizes and LSN values
 * are non-negative. Uptime is non-negative milliseconds.
 *
 * <p>Validates: Requirements 20.6
 */
public class StorageNodeStatusArbitrary {

    private static final String[] AVAILABILITY_ZONES = {"az-a", "az-b", "az-c"};

    public static Arbitrary<StorageNodeStatus> arbitrary() {
        Arbitrary<String> nodeIds = Arbitraries.strings().alpha().numeric()
                .ofMinLength(8).ofMaxLength(36);
        Arbitrary<String> azs = Arbitraries.of(AVAILABILITY_ZONES);
        Arbitrary<NodeHealth> healths = Arbitraries.of(NodeHealth.HEALTHY, NodeHealth.UNHEALTHY, NodeHealth.STARTING);
        Arbitrary<Long> diskBytes = Arbitraries.longs().between(0L, 100L * 1024 * 1024 * 1024); // 0–100 GB
        Arbitrary<Long> walBytes = Arbitraries.longs().between(0L, 1L * 1024 * 1024 * 1024);    // 0–1 GB
        Arbitrary<Long> lsns = Arbitraries.longs().greaterOrEqual(0L);
        Arbitrary<Long> uptimes = Arbitraries.longs().between(0L, 30L * 24 * 60 * 60 * 1000);  // 0–30 days

        return Combinators.combine(nodeIds, azs, healths, diskBytes, walBytes, lsns, uptimes)
                .as(StorageNodeStatus::new);
    }

    private StorageNodeStatusArbitrary() {}
}

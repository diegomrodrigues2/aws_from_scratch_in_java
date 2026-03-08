package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.KeyRange;
import com.mycloud.dynamodb.model.Partition;
import com.mycloud.dynamodb.model.PartitionStatus;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Generates a valid list of {@link Partition} objects whose {@link KeyRange}s are
 * disjoint and together cover {@code [0, Long.MAX_VALUE]}.
 *
 * <p>Produces 1–64 partitions by splitting the full hash space at random boundary points.
 *
 * <p>Validates: Requirements 20.5
 */
public class PartitionMapArbitrary {

    public static Arbitrary<List<Partition>> arbitrary() {
        return Arbitraries.integers().between(1, 64).flatMap(PartitionMapArbitrary::partitionsOfSize);
    }

    private static Arbitrary<List<Partition>> partitionsOfSize(int count) {
        if (count == 1) {
            return Arbitraries.just(singlePartition());
        }
        // Generate (count - 1) sorted split points within (0, Long.MAX_VALUE)
        return Arbitraries.longs().between(1L, Long.MAX_VALUE - 1)
                .list().ofSize(count - 1)
                .map(points -> buildPartitions(count, points));
    }

    private static List<Partition> singlePartition() {
        List<Partition> result = new ArrayList<>(1);
        result.add(partition("table-1", new KeyRange(0, Long.MAX_VALUE)));
        return result;
    }

    private static List<Partition> buildPartitions(int count, List<Long> rawPoints) {
        // Sort and deduplicate boundary points
        List<Long> boundaries = rawPoints.stream()
                .distinct()
                .sorted()
                .collect(java.util.stream.Collectors.toList());

        // If deduplication reduced the count, pad with evenly-spaced points
        while (boundaries.size() < count - 1) {
            long step = Long.MAX_VALUE / count;
            boundaries.add(step * (boundaries.size() + 1));
            boundaries = boundaries.stream().distinct().sorted()
                    .collect(java.util.stream.Collectors.toList());
        }
        // Trim to exactly count-1 boundaries
        boundaries = boundaries.subList(0, count - 1);

        String tableId = "table-" + UUID.randomUUID().toString().substring(0, 8);
        List<Partition> partitions = new ArrayList<>(count);
        long start = 0;
        for (int i = 0; i < boundaries.size(); i++) {
            long end = boundaries.get(i) - 1;
            if (end < start) end = start; // safety guard
            partitions.add(partition(tableId, new KeyRange(start, end)));
            start = boundaries.get(i);
        }
        partitions.add(partition(tableId, new KeyRange(start, Long.MAX_VALUE)));
        return partitions;
    }

    private static Partition partition(String tableId, KeyRange range) {
        return new Partition(
                UUID.randomUUID().toString(),
                tableId,
                range,
                "rg-" + UUID.randomUUID().toString().substring(0, 8),
                PartitionStatus.ACTIVE,
                0L, 0L, 0L);
    }

    private PartitionMapArbitrary() {}
}

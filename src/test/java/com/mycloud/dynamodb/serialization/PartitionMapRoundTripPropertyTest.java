package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;
import net.jqwik.api.*;

import java.util.List;

/**
 * Property 2: Round-trip de serialização PartitionMap.
 *
 * <p>For any list of Partitions, serializing to JSON and parsing back must produce
 * an equivalent list.
 *
 * <p><b>Validates: Requirements 3.8, 3.9, 3.10</b>
 */
class PartitionMapRoundTripPropertyTest {

    private final PartitionMapSerializer serializer = new PartitionMapSerializer();
    private final PartitionMapParser parser = new PartitionMapParser();

    @Property(tries = 100)
    void roundTripPreservesPartitionMap(@ForAll("partitionLists") List<Partition> original) {
        String json = serializer.serialize(original);
        List<Partition> parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<List<Partition>> partitionLists() {
        return partition().list().ofMaxSize(10);
    }

    private Arbitrary<Partition> partition() {
        return Combinators.combine(
                id("part-"),
                id("tbl-"),
                keyRange(),
                id("rg-"),
                Arbitraries.of(PartitionStatus.values()),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2),
                Arbitraries.longs().between(0, 100000),
                Arbitraries.longs().between(0, 100000)
        ).as(Partition::new);
    }

    private Arbitrary<KeyRange> keyRange() {
        return Arbitraries.longs().between(Long.MIN_VALUE, Long.MAX_VALUE - 1).flatMap(start ->
                Arbitraries.longs().between(start, Long.MAX_VALUE).map(end -> new KeyRange(start, end))
        );
    }

    private Arbitrary<String> id(String prefix) {
        return Arbitraries.strings().withCharRange('a', 'f').ofMinLength(4).ofMaxLength(8)
                .map(s -> prefix + s);
    }
}

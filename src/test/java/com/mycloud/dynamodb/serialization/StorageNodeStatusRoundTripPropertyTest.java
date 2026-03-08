package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;
import net.jqwik.api.*;

/**
 * Property 4: Round-trip de serialização StorageNodeStatus.
 *
 * <p>For any valid StorageNodeStatus, serializing to JSON and parsing back must produce
 * an equivalent object.
 *
 * <p><b>Validates: Requirements 6.11, 6.12, 6.13</b>
 */
class StorageNodeStatusRoundTripPropertyTest {

    private final StorageNodeStatusSerializer serializer = new StorageNodeStatusSerializer();
    private final StorageNodeStatusParser parser = new StorageNodeStatusParser();

    @Property(tries = 100)
    void roundTripPreservesStorageNodeStatus(@ForAll("statuses") StorageNodeStatus original) {
        String json = serializer.serialize(original);
        StorageNodeStatus parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<StorageNodeStatus> statuses() {
        return Combinators.combine(
                id("node-"),
                Arbitraries.of("us-east-1a", "us-east-1b", "us-east-1c"),
                Arbitraries.of(NodeHealth.values()),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2)
        ).as(StorageNodeStatus::new);
    }

    private Arbitrary<String> id(String prefix) {
        return Arbitraries.strings().withCharRange('a', 'f').ofMinLength(4).ofMaxLength(8)
                .map(s -> prefix + s);
    }
}

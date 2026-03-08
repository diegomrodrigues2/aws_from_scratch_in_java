package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;
import net.jqwik.api.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Property 3: Round-trip de serialização WALEntry.
 *
 * <p>For any valid WALEntry, serializing to JSON and parsing back must produce
 * an equivalent object.
 *
 * <p><b>Validates: Requirements 4.9, 4.10, 4.11</b>
 */
class WALEntryRoundTripPropertyTest {

    private final WALEntrySerializer serializer = new WALEntrySerializer();
    private final WALEntryParser parser = new WALEntryParser();

    @Property(tries = 100)
    void roundTripPreservesWALEntry(@ForAll("walEntries") WALEntry original) {
        String json = serializer.serialize(original);
        WALEntry parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<WALEntry> walEntries() {
        return Combinators.combine(
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2),
                id("part-"),
                Arbitraries.of(OperationType.values()),
                safeString(),
                safeString().optional().map(opt -> opt.orElse(null)),
                attributeMaps(),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2),
                safeString()
        ).as(WALEntry::new);
    }

    private Arbitrary<Map<String, AttributeValue>> attributeMaps() {
        return attributeValue().list().ofMaxSize(5).map(entries -> {
            Map<String, AttributeValue> map = new LinkedHashMap<>();
            for (int i = 0; i < entries.size(); i++) {
                map.put("attr" + i, entries.get(i));
            }
            return map;
        });
    }

    private Arbitrary<AttributeValue> attributeValue() {
        return Combinators.combine(
                Arbitraries.of(AttributeType.values()),
                safeString()
        ).as(AttributeValue::new);
    }

    private Arbitrary<String> safeString() {
        return Arbitraries.strings()
                .withCharRange('a', 'z')
                .ofMinLength(1).ofMaxLength(16);
    }

    private Arbitrary<String> id(String prefix) {
        return Arbitraries.strings().withCharRange('a', 'f').ofMinLength(4).ofMaxLength(8)
                .map(s -> prefix + s);
    }
}

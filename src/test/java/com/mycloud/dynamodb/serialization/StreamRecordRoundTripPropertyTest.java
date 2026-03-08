package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;
import net.jqwik.api.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Property 8: Round-trip de serialização StreamRecord.
 *
 * <p>For any valid StreamRecord, serializing to JSON and parsing back must produce
 * an equivalent object.
 *
 * <p><b>Validates: Requirements 12.10, 12.11, 12.12</b>
 */
class StreamRecordRoundTripPropertyTest {

    private final StreamRecordSerializer serializer = new StreamRecordSerializer();
    private final StreamRecordParser parser = new StreamRecordParser();

    @Property(tries = 100)
    void roundTripPreservesStreamRecord(@ForAll("streamRecords") StreamRecord original) {
        String json = serializer.serialize(original);
        StreamRecord parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<StreamRecord> streamRecords() {
        return Combinators.combine(
                seqNumber(),
                Arbitraries.of(EventType.values()),
                attrMap(),
                attrMap().optional().map(opt -> opt.orElse(null)),
                attrMap().optional().map(opt -> opt.orElse(null)),
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2)
        ).as(StreamRecord::new);
    }

    private Arbitrary<Map<String, AttributeValue>> attrMap() {
        return attrValue().list().ofMaxSize(5).map(entries -> {
            Map<String, AttributeValue> map = new LinkedHashMap<>();
            for (int i = 0; i < entries.size(); i++) {
                map.put("k" + i, entries.get(i));
            }
            return map;
        });
    }

    private Arbitrary<AttributeValue> attrValue() {
        return Combinators.combine(
                Arbitraries.of(AttributeType.values()),
                safeString()
        ).as(AttributeValue::new);
    }

    private Arbitrary<String> seqNumber() {
        return Arbitraries.longs().between(0, Long.MAX_VALUE / 2)
                .map(n -> String.format("%020d", n));
    }

    private Arbitrary<String> safeString() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(16);
    }
}

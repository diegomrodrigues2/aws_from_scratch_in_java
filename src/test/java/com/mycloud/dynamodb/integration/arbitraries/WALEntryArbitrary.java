package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.OperationType;
import com.mycloud.dynamodb.model.WALEntry;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

import java.util.HashMap;
import java.util.Map;

/**
 * Generates valid {@link WALEntry} objects for property-based tests.
 *
 * <p>LSNs are positive longs. Operation type covers all three variants.
 * The item payload contains 0–10 attributes. Checksum is a non-empty hex string.
 *
 * <p>Validates: Requirements 20.3, 20.4
 */
public class WALEntryArbitrary {

    public static Arbitrary<WALEntry> arbitrary() {
        Arbitrary<Long> lsns = Arbitraries.longs().greaterOrEqual(1L);
        Arbitrary<String> partitionIds = Arbitraries.strings().alpha().numeric()
                .ofMinLength(8).ofMaxLength(36);
        Arbitrary<OperationType> opTypes = Arbitraries.of(OperationType.values());
        Arbitrary<String> partitionKeys = Arbitraries.strings().alpha().numeric()
                .ofMinLength(1).ofMaxLength(64);
        Arbitrary<String> sortKeys = Arbitraries.strings().alpha().numeric()
                .ofMinLength(1).ofMaxLength(64);
        Arbitrary<Boolean> hasSortKey = Arbitraries.of(true, false);
        Arbitrary<Long> timestamps = Arbitraries.longs().greaterOrEqual(0L);
        Arbitrary<String> checksums = Arbitraries.strings()
                .withChars("0123456789abcdef").ofMinLength(8).ofMaxLength(64);

        return Combinators.combine(lsns, partitionIds, opTypes, partitionKeys, sortKeys, hasSortKey, timestamps, checksums)
                .flatAs((lsn, pid, op, pk, sk, useSk, ts, checksum) ->
                        itemPayload(op).map(payload ->
                                new WALEntry(lsn, pid, op, pk, useSk ? sk : null, payload, ts, checksum)));
    }

    private static Arbitrary<Map<String, AttributeValue>> itemPayload(OperationType op) {
        // DELETE_ITEM entries typically have no payload
        if (op == OperationType.DELETE_ITEM) {
            return Arbitraries.just(new HashMap<>());
        }
        return Arbitraries.integers().between(0, 10).flatMap(count -> {
            if (count == 0) return Arbitraries.just(new HashMap<>());
            return AttributeValueArbitrary.arbitrary().list().ofSize(count).map(vals -> {
                Map<String, AttributeValue> map = new HashMap<>();
                for (int i = 0; i < vals.size(); i++) {
                    map.put("field" + i, vals.get(i));
                }
                return map;
            });
        });
    }

    private WALEntryArbitrary() {}
}

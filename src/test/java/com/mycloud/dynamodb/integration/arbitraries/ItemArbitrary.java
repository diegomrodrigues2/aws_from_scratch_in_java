package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.Item;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

import java.util.HashMap;
import java.util.Map;

/**
 * Generates valid {@link Item} objects for property-based tests.
 *
 * <p>Each item has a non-null partition key, an optional sort key, and 0–25
 * additional attributes. Total size is kept well under the 400 KB limit by
 * constraining attribute value lengths.
 *
 * <p>Validates: Requirements 3.7, 20.2
 */
public class ItemArbitrary {

    /** Max attribute value string length chosen so 25 attrs stay well under 400 KB. */
    private static final int MAX_ATTR_VALUE_LENGTH = 512;

    public static Arbitrary<Item> arbitrary() {
        Arbitrary<String> keys = Arbitraries.strings().alpha().numeric()
                .ofMinLength(1).ofMaxLength(64);
        Arbitrary<String> optionalSortKey = Arbitraries.strings().alpha().numeric()
                .ofMinLength(1).ofMaxLength(64);
        Arbitrary<Boolean> hasSortKey = Arbitraries.of(true, false);
        Arbitrary<Integer> attrCount = Arbitraries.integers().between(0, 25);

        return Combinators.combine(keys, optionalSortKey, hasSortKey, attrCount)
                .flatAs((pk, sk, useSk, count) ->
                        attributeMap(count).map(attrs ->
                                new Item(pk, useSk ? sk : null, attrs)));
    }

    private static Arbitrary<Map<String, AttributeValue>> attributeMap(int count) {
        if (count == 0) {
            return Arbitraries.just(new HashMap<>());
        }
        return Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(32)
                .list().ofSize(count)
                .flatMap(keys -> {
                    Arbitrary<AttributeValue> values = smallAttributeValue();
                    return values.list().ofSize(count).map(vals -> {
                        Map<String, AttributeValue> map = new HashMap<>();
                        for (int i = 0; i < keys.size(); i++) {
                            map.put("attr_" + keys.get(i) + "_" + i, vals.get(i));
                        }
                        return map;
                    });
                });
    }

    private static Arbitrary<AttributeValue> smallAttributeValue() {
        return Arbitraries.strings().alpha().numeric()
                .ofMinLength(1).ofMaxLength(MAX_ATTR_VALUE_LENGTH)
                .map(v -> new com.mycloud.dynamodb.model.AttributeValue(
                        com.mycloud.dynamodb.model.AttributeType.STRING, v));
    }

    private ItemArbitrary() {}
}

package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;
import net.jqwik.api.*;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Property 6: Round-trip de serialização Item.
 *
 * <p>For any valid Item with attributes of varied types, serializing to JSON and parsing
 * back must produce an equivalent object.
 *
 * <p><b>Validates: Requirements 9.11, 9.12, 9.13</b>
 */
class ItemRoundTripPropertyTest {

    private final ItemSerializer serializer = new ItemSerializer();
    private final ItemParser parser = new ItemParser();

    @Property(tries = 100)
    void roundTripPreservesItem(@ForAll("items") Item original) {
        String json = serializer.serialize(original);
        Item parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<Item> items() {
        return Combinators.combine(
                safeString(),
                safeString().optional().map(opt -> opt.orElse(null)),
                attributeMaps()
        ).as(Item::new)
         // Item validates size; keep attributes small to stay under 400KB
         .filter(item -> true);
    }

    private Arbitrary<Map<String, AttributeValue>> attributeMaps() {
        return attributeEntry().list().ofMaxSize(8).map(entries -> {
            Map<String, AttributeValue> map = new LinkedHashMap<>();
            for (int i = 0; i < entries.size(); i++) {
                map.put("attr" + i, entries.get(i));
            }
            return map;
        });
    }

    private Arbitrary<AttributeValue> attributeEntry() {
        // Cover all three AttributeType variants
        return Arbitraries.of(AttributeType.values()).flatMap(type ->
                safeString().map(val -> new AttributeValue(type, val))
        );
    }

    private Arbitrary<String> safeString() {
        return Arbitraries.strings()
                .withCharRange('a', 'z')
                .ofMinLength(1).ofMaxLength(20);
    }
}

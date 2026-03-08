package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.TokenBucketState;
import net.jqwik.api.*;

/**
 * Property 5: Round-trip de serialização TokenBucketState.
 *
 * <p>For any valid TokenBucketState, serializing to JSON and parsing back must produce
 * an equivalent object.
 *
 * <p><b>Validates: Requirements 8.9, 8.10, 8.11</b>
 */
class TokenBucketStateRoundTripPropertyTest {

    private final TokenBucketStateSerializer serializer = new TokenBucketStateSerializer();
    private final TokenBucketStateParser parser = new TokenBucketStateParser();

    @Property(tries = 100)
    void roundTripPreservesTokenBucketState(@ForAll("states") TokenBucketState original) {
        String json = serializer.serialize(original);
        TokenBucketState parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<TokenBucketState> states() {
        // Use finite doubles only — NaN/Infinity are not valid JSON
        Arbitrary<Double> finiteDouble = Arbitraries.doubles()
                .between(0.0, 1_000_000.0)
                .filter(d -> !d.isNaN() && !d.isInfinite());

        return Combinators.combine(
                id("tbl-"),
                finiteDouble,
                finiteDouble,
                finiteDouble,
                finiteDouble,
                finiteDouble,
                finiteDouble,
                Arbitraries.longs().between(0, Long.MAX_VALUE / 2)
        ).as(TokenBucketState::new);
    }

    private Arbitrary<String> id(String prefix) {
        return Arbitraries.strings().withCharRange('a', 'f').ofMinLength(4).ofMaxLength(8)
                .map(s -> prefix + s);
    }
}

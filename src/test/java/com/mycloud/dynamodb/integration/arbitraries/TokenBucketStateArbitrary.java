package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.TokenBucketState;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/**
 * Generates valid {@link TokenBucketState} objects for property-based tests.
 *
 * <p>Invariants enforced:
 * <ul>
 *   <li>{@code availableReadTokens} ∈ [0, maxReadTokens]</li>
 *   <li>{@code availableWriteTokens} ∈ [0, maxWriteTokens]</li>
 *   <li>Refill rates are positive</li>
 *   <li>{@code lastRefillTimestamp} is a non-negative epoch millis value</li>
 * </ul>
 *
 * <p>Validates: Requirements 20.6
 */
public class TokenBucketStateArbitrary {

    public static Arbitrary<TokenBucketState> arbitrary() {
        Arbitrary<String> tableIds = Arbitraries.strings().alpha().numeric()
                .ofMinLength(8).ofMaxLength(36);
        Arbitrary<Double> maxTokens = Arbitraries.doubles().between(1.0, 10_000.0);
        Arbitrary<Double> refillRates = Arbitraries.doubles().between(0.1, 1_000.0);
        Arbitrary<Long> timestamps = Arbitraries.longs().between(0L, System.currentTimeMillis() + 86_400_000L);

        return Combinators.combine(tableIds, maxTokens, maxTokens, refillRates, refillRates, timestamps)
                .flatAs((tableId, maxRead, maxWrite, readRate, writeRate, ts) ->
                        Combinators.combine(
                                Arbitraries.doubles().between(0.0, maxRead),
                                Arbitraries.doubles().between(0.0, maxWrite)
                        ).as((availRead, availWrite) ->
                                new TokenBucketState(tableId, availRead, availWrite,
                                        maxRead, maxWrite, readRate, writeRate, ts)));
    }

    private TokenBucketStateArbitrary() {}
}

package com.mycloud.dynamodb.integration.arbitraries;

import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

/**
 * Generates valid DynamoDB condition expression strings for property-based tests.
 *
 * <p>Produces expressions of the following forms:
 * <ul>
 *   <li>{@code attribute_not_exists(#attr)}</li>
 *   <li>{@code attribute_exists(#attr)}</li>
 *   <li>{@code #attr = :val}</li>
 *   <li>{@code #attr > :val}</li>
 *   <li>{@code #attr < :val}</li>
 *   <li>{@code #attr >= :val}</li>
 *   <li>{@code #attr <= :val}</li>
 *   <li>{@code #attr <> :val}</li>
 * </ul>
 *
 * <p>Validates: Requirements 6.6
 */
public class ConditionExpressionArbitrary {

    private static final String[] COMPARISON_OPS = {"=", ">", "<", ">=", "<=", "<>"};

    public static Arbitrary<String> arbitrary() {
        Arbitrary<String> attrNames = Arbitraries.strings().alpha()
                .ofMinLength(1).ofMaxLength(32);

        Arbitrary<String> functionExpressions = attrNames.flatMap(attr ->
                Arbitraries.of("attribute_not_exists", "attribute_exists")
                        .map(fn -> fn + "(#" + attr + ")"));

        Arbitrary<String> comparisonExpressions = Combinators.combine(
                attrNames,
                Arbitraries.of(COMPARISON_OPS),
                Arbitraries.strings().alpha().numeric().ofMinLength(1).ofMaxLength(32)
        ).as((attr, op, val) -> "#" + attr + " " + op + " :" + val);

        return Arbitraries.oneOf(functionExpressions, comparisonExpressions);
    }

    private ConditionExpressionArbitrary() {}
}

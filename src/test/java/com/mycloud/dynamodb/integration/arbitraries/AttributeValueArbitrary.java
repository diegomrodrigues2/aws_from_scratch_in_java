package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;

/**
 * Internal helper generating valid {@link AttributeValue} instances.
 * Used by other Arbitrary providers — not exposed as a standalone test provider.
 */
class AttributeValueArbitrary {

    static Arbitrary<AttributeValue> arbitrary() {
        Arbitrary<AttributeValue> strings = Arbitraries.strings()
                .alpha().numeric().ofMinLength(1).ofMaxLength(64)
                .map(v -> new AttributeValue(AttributeType.STRING, v));

        Arbitrary<AttributeValue> numbers = Arbitraries.bigDecimals()
                .between(java.math.BigDecimal.valueOf(-1_000_000), java.math.BigDecimal.valueOf(1_000_000))
                .map(v -> new AttributeValue(AttributeType.NUMBER, v.toPlainString()));

        Arbitrary<AttributeValue> binaries = Arbitraries.bytes()
                .array(byte[].class).ofMinSize(1).ofMaxSize(64)
                .map(v -> new AttributeValue(AttributeType.BINARY, v));

        return Arbitraries.oneOf(strings, numbers, binaries);
    }

    private AttributeValueArbitrary() {}
}

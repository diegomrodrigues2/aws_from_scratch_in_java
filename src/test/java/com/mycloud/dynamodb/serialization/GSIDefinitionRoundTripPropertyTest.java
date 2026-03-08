package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.*;
import net.jqwik.api.*;

import java.util.List;

/**
 * Property 7: Round-trip de serialização GSIDefinition.
 *
 * <p>For any valid GSIDefinition, serializing to JSON and parsing back must produce
 * an equivalent object.
 *
 * <p><b>Validates: Requirements 11.10, 11.11, 11.12</b>
 */
class GSIDefinitionRoundTripPropertyTest {

    private final GSIDefinitionSerializer serializer = new GSIDefinitionSerializer();
    private final GSIDefinitionParser parser = new GSIDefinitionParser();

    @Property(tries = 100)
    void roundTripPreservesGSIDefinition(@ForAll("gsiDefinitions") GSIDefinition original) {
        String json = serializer.serialize(original);
        GSIDefinition parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    @Provide
    Arbitrary<GSIDefinition> gsiDefinitions() {
        return Combinators.combine(
                name(),
                attrDef(),
                attrDef().optional().map(opt -> opt.orElse(null)),
                Arbitraries.of(ProjectionType.values()),
                name().list().ofMaxSize(4),
                throughput()
        ).as(GSIDefinition::new);
    }

    private Arbitrary<AttributeDefinition> attrDef() {
        return Combinators.combine(
                name(),
                Arbitraries.of(AttributeType.values())
        ).as(AttributeDefinition::new);
    }

    private Arbitrary<ProvisionedThroughput> throughput() {
        return Combinators.combine(
                Arbitraries.longs().between(1, 10000),
                Arbitraries.longs().between(1, 10000)
        ).as(ProvisionedThroughput::new);
    }

    private Arbitrary<String> name() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(12);
    }
}

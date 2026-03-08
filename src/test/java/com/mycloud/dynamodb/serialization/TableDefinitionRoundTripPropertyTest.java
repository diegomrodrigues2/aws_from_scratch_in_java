package com.mycloud.dynamodb.serialization;

import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import com.mycloud.dynamodb.model.StreamSpecification;
import com.mycloud.dynamodb.model.StreamViewType;
import com.mycloud.dynamodb.model.TableStatus;
import net.jqwik.api.*;

import java.util.List;

/**
 * Property 1: Round-trip de serialização TableDefinition.
 *
 * <p>For any valid Table, serializing to JSON and parsing back must produce
 * an equivalent object.
 *
 * <p><b>Validates: Requirements 1.10, 1.11, 1.12</b>
 */
class TableDefinitionRoundTripPropertyTest {

    private final TableDefinitionSerializer serializer = new TableDefinitionSerializer();
    private final TableDefinitionParser parser = new TableDefinitionParser();

    @Property(tries = 100)
    void roundTripPreservesTableDefinition(
            @ForAll("tableIds") String tableId,
            @ForAll("accountIds") String accountId,
            @ForAll("regions") String region,
            @ForAll("tableNames") String tableName,
            @ForAll("keySchemas") KeySchema keySchema,
            @ForAll("throughputs") ProvisionedThroughput throughput,
            @ForAll("tableStatuses") TableStatus status,
            @ForAll("lsiLists") List<LSIDefinition> lsis,
            @ForAll("gsiLists") List<GSIDefinition> gsis,
            @ForAll("streamSpecs") StreamSpecification streamSpec,
            @ForAll("timestamps") long createdAt) {

        com.mycloud.dynamodb.model.Table original = new com.mycloud.dynamodb.model.Table(
                tableId, accountId, region, tableName, keySchema, throughput,
                status, lsis, gsis, streamSpec, createdAt);
        String json = serializer.serialize(original);
        com.mycloud.dynamodb.model.Table parsed = parser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError(
                    "Round-trip failed.\n  original: " + original + "\n  parsed:   " + parsed);
        }
    }

    // -------------------------------------------------------------------------
    // Arbitrary providers
    // -------------------------------------------------------------------------

    @Provide
    Arbitrary<String> tableIds() { return id("tbl-"); }

    @Provide
    Arbitrary<String> accountIds() { return id("acc-"); }

    @Provide
    Arbitrary<String> regions() {
        return Arbitraries.of("us-east-1", "us-west-2", "eu-west-1");
    }

    @Provide
    Arbitrary<String> tableNames() {
        return Arbitraries.strings().withCharRange('a', 'z').ofMinLength(3).ofMaxLength(20);
    }

    @Provide
    Arbitrary<KeySchema> keySchemas() {
        return Combinators.combine(attrDefs(), optionalAttrDef())
                .as(KeySchema::new);
    }

    @Provide
    Arbitrary<ProvisionedThroughput> throughputs() {
        return Combinators.combine(
                Arbitraries.longs().between(1, 10000),
                Arbitraries.longs().between(1, 10000)
        ).as(ProvisionedThroughput::new);
    }

    @Provide
    Arbitrary<TableStatus> tableStatuses() {
        return Arbitraries.of(TableStatus.values());
    }

    @Provide
    Arbitrary<List<LSIDefinition>> lsiLists() {
        return lsiDef().list().ofMaxSize(3);
    }

    @Provide
    Arbitrary<List<GSIDefinition>> gsiLists() {
        return gsiDef().list().ofMaxSize(3);
    }

    @Provide
    Arbitrary<StreamSpecification> streamSpecs() {
        return Arbitraries.of(Boolean.TRUE, Boolean.FALSE).flatMap(enabled -> {
            if (enabled) {
                return Arbitraries.of(StreamViewType.values())
                        .map(svt -> new StreamSpecification(true, svt));
            }
            return Arbitraries.just(new StreamSpecification(false, null));
        });
    }

    @Provide
    Arbitrary<Long> timestamps() {
        return Arbitraries.longs().between(0, Long.MAX_VALUE / 2);
    }

    // -------------------------------------------------------------------------
    // Helpers
    // -------------------------------------------------------------------------

    private Arbitrary<AttributeDefinition> attrDefs() {
        return Combinators.combine(
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(10),
                Arbitraries.of(AttributeType.values())
        ).as(AttributeDefinition::new);
    }

    private Arbitrary<AttributeDefinition> optionalAttrDef() {
        return attrDefs().optional().map(opt -> opt.orElse(null));
    }

    private Arbitrary<LSIDefinition> lsiDef() {
        return Combinators.combine(
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(10),
                attrDefs(),
                Arbitraries.of(ProjectionType.values()),
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8)
                        .list().ofMaxSize(3)
        ).as(LSIDefinition::new);
    }

    private Arbitrary<GSIDefinition> gsiDef() {
        return Combinators.combine(
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(10),
                attrDefs(),
                optionalAttrDef(),
                Arbitraries.of(ProjectionType.values()),
                Arbitraries.strings().withCharRange('a', 'z').ofMinLength(1).ofMaxLength(8)
                        .list().ofMaxSize(3),
                Combinators.combine(
                        Arbitraries.longs().between(1, 10000),
                        Arbitraries.longs().between(1, 10000)
                ).as(ProvisionedThroughput::new)
        ).as(GSIDefinition::new);
    }

    private Arbitrary<String> id(String prefix) {
        return Arbitraries.strings().withCharRange('a', 'f').ofMinLength(4).ofMaxLength(8)
                .map(s -> prefix + s);
    }
}

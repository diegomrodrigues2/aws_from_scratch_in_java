package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.api.CreateTableRequest;
import com.mycloud.dynamodb.model.AttributeDefinition;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.GSIDefinition;
import com.mycloud.dynamodb.model.KeySchema;
import com.mycloud.dynamodb.model.LSIDefinition;
import com.mycloud.dynamodb.model.ProjectionType;
import com.mycloud.dynamodb.model.ProvisionedThroughput;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

import java.util.Collections;
import java.util.List;

/**
 * Generates valid {@link CreateTableRequest} objects for property-based tests.
 *
 * <p>Table names are 3–255 characters, alphanumeric with hyphens/underscores.
 * Throughput is 1–1000 RCU/WCU. Optionally includes 0–2 LSIs and 0–5 GSIs.
 *
 * <p>Validates: Requirements 2.7, 20.1
 */
public class TableDefinitionArbitrary {

    public static Arbitrary<CreateTableRequest> arbitrary() {
        Arbitrary<String> tableNames = validTableName();
        Arbitrary<KeySchema> keySchemas = keySchema();
        Arbitrary<ProvisionedThroughput> throughputs = throughput();
        Arbitrary<List<LSIDefinition>> lsiLists = lsiList();
        Arbitrary<List<GSIDefinition>> gsiLists = gsiList();

        return Combinators.combine(tableNames, keySchemas, throughputs, lsiLists, gsiLists)
                .as((name, ks, tp, lsis, gsis) ->
                        new CreateTableRequest("test-account", "us-east-1", name, ks, tp, lsis, gsis, null));
    }

    static Arbitrary<String> validTableName() {
        // First char must be alphanumeric; rest can include hyphens and underscores
        Arbitrary<String> prefix = Arbitraries.strings()
                .withChars("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789")
                .ofMinLength(1).ofMaxLength(1);
        Arbitrary<String> rest = Arbitraries.strings()
                .withChars("abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-_")
                .ofMinLength(2).ofMaxLength(254);
        return Combinators.combine(prefix, rest).as((p, r) -> p + r);
    }

    private static Arbitrary<KeySchema> keySchema() {
        Arbitrary<AttributeDefinition> pk = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(32)
                .map(name -> new AttributeDefinition(name, AttributeType.STRING));
        Arbitrary<AttributeDefinition> sk = Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(32)
                .map(name -> new AttributeDefinition("sk_" + name, AttributeType.STRING));
        Arbitrary<Boolean> hasSortKey = Arbitraries.of(true, false);

        return Combinators.combine(pk, sk, hasSortKey)
                .as((p, s, useSk) -> new KeySchema(p, useSk ? s : null));
    }

    private static Arbitrary<ProvisionedThroughput> throughput() {
        return Combinators.combine(
                Arbitraries.longs().between(1, 1000),
                Arbitraries.longs().between(1, 1000)
        ).as(ProvisionedThroughput::new);
    }

    private static Arbitrary<List<LSIDefinition>> lsiList() {
        Arbitrary<LSIDefinition> lsi = Arbitraries.strings().alpha().ofMinLength(3).ofMaxLength(32)
                .map(name -> new LSIDefinition(
                        "lsi-" + name,
                        new AttributeDefinition("lsi_sk_" + name, AttributeType.STRING),
                        ProjectionType.ALL,
                        Collections.emptyList()));
        return lsi.list().ofMinSize(0).ofMaxSize(2);
    }

    private static Arbitrary<List<GSIDefinition>> gsiList() {
        Arbitrary<GSIDefinition> gsi = Arbitraries.strings().alpha().ofMinLength(3).ofMaxLength(32)
                .map(name -> new GSIDefinition(
                        "gsi-" + name,
                        new AttributeDefinition("gsi_pk_" + name, AttributeType.STRING),
                        null,
                        ProjectionType.ALL,
                        Collections.emptyList(),
                        new ProvisionedThroughput(5, 5)));
        return gsi.list().ofMinSize(0).ofMaxSize(5);
    }

    private TableDefinitionArbitrary() {}
}

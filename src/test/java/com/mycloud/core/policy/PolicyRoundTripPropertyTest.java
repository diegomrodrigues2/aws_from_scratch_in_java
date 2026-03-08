package com.mycloud.core.policy;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Property-based test for the Policy round-trip property.
 *
 * <p><b>Validates: Requirement 2.11</b>
 *
 * <p>Property 2: Round-trip Policy — for all valid Policy objects,
 * {@code PolicyCodec.deserialize(PolicyCodec.serialize(policy))} produces an object
 * structurally equivalent to the original.
 *
 * <p>Because {@link Policy} and {@link PolicyStatement} do not override {@code equals},
 * equivalence is verified field-by-field via {@link #assertPoliciesEquivalent}.
 */
class PolicyRoundTripPropertyTest {

    private static final int SAMPLE_SIZE = 500;
    private static final long SEED = 7L;

    // Safe characters for action/resource/id strings (no JSON special chars)
    private static final String SAFE_CHARS =
            "abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-._:*";

    // -------------------------------------------------------------------------
    // Property test
    // -------------------------------------------------------------------------

    @Test
    void roundTripHoldsForAllValidPolicies() {
        Random random = new Random(SEED);

        for (int i = 0; i < SAMPLE_SIZE; i++) {
            Policy original = generatePolicy(random);
            assertRoundTrip(original);
        }
    }

    // -------------------------------------------------------------------------
    // Round-trip assertion
    // -------------------------------------------------------------------------

    private void assertRoundTrip(Policy original) {
        String serialized = PolicyCodec.serialize(original);
        assertNotNull(serialized, "serialize must not return null");

        Policy restored;
        try {
            restored = PolicyCodec.deserialize(serialized);
        } catch (PolicyParseException e) {
            fail("PolicyCodec.deserialize threw an exception for a serialized Policy: "
                    + e.getMessage() + " (position=" + e.getPosition() + ")");
            return; // unreachable
        }

        assertPoliciesEquivalent(original, restored);
    }

    // -------------------------------------------------------------------------
    // Structural equivalence (Policy has no equals/hashCode)
    // -------------------------------------------------------------------------

    private void assertPoliciesEquivalent(Policy expected, Policy actual) {
        assertEquals(expected.getId(), actual.getId(), "Policy id must match");
        assertEquals(expected.getName(), actual.getName(), "Policy name must match");
        assertEquals(expected.getStatements().size(), actual.getStatements().size(),
                "Statement count must match");

        for (int i = 0; i < expected.getStatements().size(); i++) {
            assertStatementsEquivalent(
                    expected.getStatements().get(i),
                    actual.getStatements().get(i),
                    i);
        }
    }

    private void assertStatementsEquivalent(PolicyStatement expected, PolicyStatement actual, int index) {
        String ctx = "statement[" + index + "]";
        assertEquals(expected.getEffect(), actual.getEffect(), ctx + " effect must match");
        assertEquals(expected.getActions(), actual.getActions(), ctx + " actions must match");
        assertEquals(expected.getResources(), actual.getResources(), ctx + " resources must match");
        assertConditionsEquivalent(expected.getCondition(), actual.getCondition(), ctx + ".condition");
    }

    private void assertConditionsEquivalent(PolicyCondition expected, PolicyCondition actual, String ctx) {
        if (expected == null) {
            assertEquals(null, actual, ctx + " must be null");
            return;
        }
        assertNotNull(actual, ctx + " must not be null");

        if (expected instanceof CompositeCondition expectedComposite) {
            if (!(actual instanceof CompositeCondition actualComposite)) {
                fail(ctx + " expected CompositeCondition but got " + actual.getClass().getSimpleName());
                return;
            }
            assertEquals(expectedComposite.getOperator(), actualComposite.getOperator(),
                    ctx + " operator must match");
            assertEquals(expectedComposite.getConditions().size(), actualComposite.getConditions().size(),
                    ctx + " child condition count must match");
            for (int i = 0; i < expectedComposite.getConditions().size(); i++) {
                assertConditionsEquivalent(
                        expectedComposite.getConditions().get(i),
                        actualComposite.getConditions().get(i),
                        ctx + "[" + i + "]");
            }
        }
    }

    // -------------------------------------------------------------------------
    // Generators
    // -------------------------------------------------------------------------

    private Policy generatePolicy(Random random) {
        String id = randomString(random, 1, 16);
        String name = randomString(random, 1, 24);
        int statementCount = random.nextInt(4); // 0–3 statements
        List<PolicyStatement> statements = new ArrayList<>();
        for (int i = 0; i < statementCount; i++) {
            statements.add(generateStatement(random));
        }
        return new Policy(id, name, statements);
    }

    private PolicyStatement generateStatement(Random random) {
        Effect effect = random.nextBoolean() ? Effect.ALLOW : Effect.DENY;
        Set<String> actions = generateStringSet(random, 1, 4);
        Set<String> resources = generateStringSet(random, 1, 3);
        PolicyCondition condition = random.nextInt(3) == 0 ? generateCondition(random, 0) : null;
        return new PolicyStatement(effect, actions, resources, condition);
    }

    /** Generates a CompositeCondition with bounded recursion depth. */
    private CompositeCondition generateCondition(Random random, int depth) {
        CompositeCondition.Operator operator =
                random.nextBoolean() ? CompositeCondition.Operator.AND : CompositeCondition.Operator.OR;
        int childCount = (depth >= 2) ? 0 : random.nextInt(3); // max depth 2
        List<PolicyCondition> children = new ArrayList<>();
        for (int i = 0; i < childCount; i++) {
            children.add(generateCondition(random, depth + 1));
        }
        return new CompositeCondition(operator, children);
    }

    private Set<String> generateStringSet(Random random, int minSize, int maxSize) {
        int size = minSize + random.nextInt(maxSize - minSize + 1);
        Set<String> set = new HashSet<>();
        while (set.size() < size) {
            set.add(randomString(random, 1, 20));
        }
        return set;
    }

    /** Generates a random string using only JSON-safe characters. */
    private String randomString(Random random, int minLen, int maxLen) {
        int length = minLen + random.nextInt(maxLen - minLen + 1);
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) {
            sb.append(SAFE_CHARS.charAt(random.nextInt(SAFE_CHARS.length())));
        }
        return sb.toString();
    }
}

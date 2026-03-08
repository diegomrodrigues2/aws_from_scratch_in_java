package com.mycloud.core.policy;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link PolicyCodec} and {@link PolicyParseException}.
 *
 * <p>Covers:
 * <ul>
 *   <li>Req 2.9 — serialize a Policy to valid JSON</li>
 *   <li>Req 2.10 — parse a valid JSON string into a Policy</li>
 *   <li>Req 2.12 — descriptive error with position and nature for invalid JSON</li>
 * </ul>
 */
class PolicyCodecTest {

    // -------------------------------------------------------------------------
    // Req 2.9 — Serialization
    // -------------------------------------------------------------------------

    @Test
    void serializeSimplePolicyProducesValidJsonWithAllFields() {
        Policy policy = new Policy("p1", "ReadOnly",
                List.of(new PolicyStatement(Effect.ALLOW, Set.of("s3:GetObject"),
                        Set.of("urn:mycloud:org1:acc1:s3:bucket1"), null)));

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\"id\""), "JSON must contain id field");
        assertTrue(json.contains("\"p1\""), "JSON must contain id value");
        assertTrue(json.contains("\"name\""), "JSON must contain name field");
        assertTrue(json.contains("\"ReadOnly\""), "JSON must contain name value");
        assertTrue(json.contains("\"statements\""), "JSON must contain statements field");
        assertTrue(json.contains("\"ALLOW\""), "JSON must contain effect value");
        assertTrue(json.contains("\"s3:GetObject\""), "JSON must contain action");
        assertTrue(json.contains("\"urn:mycloud:org1:acc1:s3:bucket1\""), "JSON must contain resource");
    }

    @Test
    void serializePolicyWithDenyEffectIncludesDenyInJson() {
        Policy policy = new Policy("p2", "DenyAll",
                List.of(new PolicyStatement(Effect.DENY, Set.of("*"),
                        Set.of("*"), null)));

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\"DENY\""));
    }

    @Test
    void serializePolicyWithNullConditionIncludesNullInJson() {
        Policy policy = new Policy("p3", "NoCondition",
                List.of(new PolicyStatement(Effect.ALLOW, Set.of("ec2:Start"),
                        Set.of("urn:mycloud:org:acc:ec2:i-1"), null)));

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\"condition\":null"), "null condition must be serialized as null");
    }

    @Test
    void serializePolicyWithCompositeAndConditionIncludesTypeAndOperator() {
        CompositeCondition condition = new CompositeCondition(
                CompositeCondition.Operator.AND, List.of());
        Policy policy = new Policy("p4", "WithCondition",
                List.of(new PolicyStatement(Effect.ALLOW, Set.of("s3:Put"),
                        Set.of("urn:mycloud:org:acc:s3:b"), condition)));

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\"type\":\"composite\""));
        assertTrue(json.contains("\"operator\":\"AND\""));
    }

    @Test
    void serializePolicyWithOrConditionIncludesOrOperator() {
        CompositeCondition condition = new CompositeCondition(
                CompositeCondition.Operator.OR, List.of());
        Policy policy = new Policy("p5", "OrCondition",
                List.of(new PolicyStatement(Effect.ALLOW, Set.of("s3:Get"),
                        Set.of("urn:mycloud:org:acc:s3:b"), condition)));

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\"operator\":\"OR\""));
    }

    @Test
    void serializePolicyWithEmptyStatementsProducesEmptyArray() {
        Policy policy = new Policy("p6", "Empty", List.of());

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\"statements\":[]"));
    }

    @Test
    void serializeEscapesSpecialCharactersInStrings() {
        Policy policy = new Policy("p\"7", "Name\\With\\Backslash", List.of());

        String json = PolicyCodec.serialize(policy);

        assertTrue(json.contains("\\\""), "double-quote must be escaped");
        assertTrue(json.contains("\\\\"), "backslash must be escaped");
    }

    // -------------------------------------------------------------------------
    // Req 2.10 — Deserialization
    // -------------------------------------------------------------------------

    @Test
    void deserializeMinimalPolicyReturnsCorrectFields() throws PolicyParseException {
        String json = "{\"id\":\"p1\",\"name\":\"ReadOnly\",\"statements\":[]}";

        Policy policy = PolicyCodec.deserialize(json);

        assertEquals("p1", policy.getId());
        assertEquals("ReadOnly", policy.getName());
        assertTrue(policy.getStatements().isEmpty());
    }

    @Test
    void deserializePolicyWithAllowStatementReturnsCorrectStatement() throws PolicyParseException {
        String json = """
                {
                  "id": "p1",
                  "name": "ReadOnly",
                  "statements": [
                    {
                      "effect": "ALLOW",
                      "actions": ["s3:GetObject"],
                      "resources": ["urn:mycloud:org1:acc1:s3:bucket1"],
                      "condition": null
                    }
                  ]
                }
                """;

        Policy policy = PolicyCodec.deserialize(json);

        assertEquals(1, policy.getStatements().size());
        PolicyStatement stmt = policy.getStatements().get(0);
        assertEquals(Effect.ALLOW, stmt.getEffect());
        assertTrue(stmt.getActions().contains("s3:GetObject"));
        assertTrue(stmt.getResources().contains("urn:mycloud:org1:acc1:s3:bucket1"));
        assertNull(stmt.getCondition());
    }

    @Test
    void deserializePolicyWithDenyStatementReturnsCorrectEffect() throws PolicyParseException {
        String json = """
                {
                  "id": "p2",
                  "name": "DenyAll",
                  "statements": [
                    {
                      "effect": "DENY",
                      "actions": ["*"],
                      "resources": ["*"],
                      "condition": null
                    }
                  ]
                }
                """;

        Policy policy = PolicyCodec.deserialize(json);

        assertEquals(Effect.DENY, policy.getStatements().get(0).getEffect());
    }

    @Test
    void deserializePolicyWithCompositeAndConditionReturnsCondition() throws PolicyParseException {
        String json = """
                {
                  "id": "p3",
                  "name": "WithCondition",
                  "statements": [
                    {
                      "effect": "ALLOW",
                      "actions": ["s3:Put"],
                      "resources": ["urn:mycloud:org:acc:s3:b"],
                      "condition": {
                        "type": "composite",
                        "operator": "AND",
                        "conditions": []
                      }
                    }
                  ]
                }
                """;

        Policy policy = PolicyCodec.deserialize(json);

        PolicyCondition condition = policy.getStatements().get(0).getCondition();
        assertNotNull(condition);
        assertInstanceOf(CompositeCondition.class, condition);
        CompositeCondition composite = (CompositeCondition) condition;
        assertEquals(CompositeCondition.Operator.AND, composite.getOperator());
        assertTrue(composite.getConditions().isEmpty());
    }

    @Test
    void deserializePolicyWithNestedCompositeConditionReturnsNestedStructure() throws PolicyParseException {
        String json = """
                {
                  "id": "p4",
                  "name": "Nested",
                  "statements": [
                    {
                      "effect": "ALLOW",
                      "actions": ["ec2:Start"],
                      "resources": ["urn:mycloud:org:acc:ec2:i-1"],
                      "condition": {
                        "type": "composite",
                        "operator": "OR",
                        "conditions": [
                          {
                            "type": "composite",
                            "operator": "AND",
                            "conditions": []
                          }
                        ]
                      }
                    }
                  ]
                }
                """;

        Policy policy = PolicyCodec.deserialize(json);

        CompositeCondition outer = (CompositeCondition) policy.getStatements().get(0).getCondition();
        assertEquals(CompositeCondition.Operator.OR, outer.getOperator());
        assertEquals(1, outer.getConditions().size());
        CompositeCondition inner = (CompositeCondition) outer.getConditions().get(0);
        assertEquals(CompositeCondition.Operator.AND, inner.getOperator());
    }

    @Test
    void deserializePolicyWithMultipleActionsAndResourcesReturnsAll() throws PolicyParseException {
        String json = """
                {
                  "id": "p5",
                  "name": "Multi",
                  "statements": [
                    {
                      "effect": "ALLOW",
                      "actions": ["s3:Get", "s3:Put", "s3:Delete"],
                      "resources": ["urn:mycloud:org:acc:s3:b1", "urn:mycloud:org:acc:s3:b2"],
                      "condition": null
                    }
                  ]
                }
                """;

        Policy policy = PolicyCodec.deserialize(json);

        PolicyStatement stmt = policy.getStatements().get(0);
        assertEquals(3, stmt.getActions().size());
        assertEquals(2, stmt.getResources().size());
    }

    @Test
    void deserializeIgnoresUnknownFieldsGracefully() throws PolicyParseException {
        String json = """
                {
                  "id": "p6",
                  "name": "WithExtra",
                  "unknownField": "ignored",
                  "statements": []
                }
                """;

        Policy policy = PolicyCodec.deserialize(json);

        assertEquals("p6", policy.getId());
    }

    // -------------------------------------------------------------------------
    // Req 2.12 — Invalid JSON: descriptive errors with position and nature
    // -------------------------------------------------------------------------

    @Test
    void deserializeNullInputThrowsAtPositionZero() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize(null));

        assertEquals(0, ex.getPosition());
        assertNotNull(ex.getNature());
        assertNotNull(ex.getMessage());
    }

    @Test
    void deserializeEmptyStringThrowsWithPositionAndNature() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize(""));

        assertTrue(ex.getPosition() >= 0);
        assertNotNull(ex.getNature());
        assertNotNull(ex.getMessage());
    }

    @Test
    void deserializeMissingOpenBraceThrowsWithPositionAndNature() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize("\"id\":\"p1\""));

        assertTrue(ex.getPosition() >= 0);
        assertNotNull(ex.getNature());
        assertTrue(ex.getMessage().contains("'{'") || ex.getMessage().contains("{"),
                "message should mention missing '{', got: " + ex.getMessage());
    }

    @Test
    void deserializeUnterminatedStringThrowsWithPositionAndNature() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize("{\"id\":\"unterminated"));

        assertTrue(ex.getPosition() > 0, "position should be > 0 for mid-string error");
        assertNotNull(ex.getNature());
        assertNotNull(ex.getMessage());
    }

    @Test
    void deserializeMissingRequiredFieldIdThrowsWithDescriptiveMessage() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize("{\"name\":\"N\",\"statements\":[]}"));

        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains("id"),
                "message should mention missing 'id' field, got: " + ex.getMessage());
    }

    @Test
    void deserializeMissingRequiredFieldNameThrowsWithDescriptiveMessage() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize("{\"id\":\"p1\",\"statements\":[]}"));

        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains("name"),
                "message should mention missing 'name' field, got: " + ex.getMessage());
    }

    @Test
    void deserializeInvalidEffectValueThrowsWithPositionAndNature() {
        String json = """
                {
                  "id": "p1",
                  "name": "Bad",
                  "statements": [
                    {
                      "effect": "GRANT",
                      "actions": [],
                      "resources": [],
                      "condition": null
                    }
                  ]
                }
                """;

        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize(json));

        assertTrue(ex.getPosition() >= 0);
        assertNotNull(ex.getNature());
        assertTrue(ex.getMessage().contains("GRANT") || ex.getMessage().contains("effect"),
                "message should mention invalid effect, got: " + ex.getMessage());
    }

    @Test
    void deserializeInvalidOperatorValueThrowsWithPositionAndNature() {
        String json = """
                {
                  "id": "p1",
                  "name": "Bad",
                  "statements": [
                    {
                      "effect": "ALLOW",
                      "actions": [],
                      "resources": [],
                      "condition": {
                        "type": "composite",
                        "operator": "XOR",
                        "conditions": []
                      }
                    }
                  ]
                }
                """;

        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize(json));

        assertTrue(ex.getPosition() >= 0);
        assertNotNull(ex.getNature());
        assertTrue(ex.getMessage().contains("XOR") || ex.getMessage().contains("operator"),
                "message should mention invalid operator, got: " + ex.getMessage());
    }

    @Test
    void deserializeUnknownConditionTypeThrowsWithPositionAndNature() {
        String json = """
                {
                  "id": "p1",
                  "name": "Bad",
                  "statements": [
                    {
                      "effect": "ALLOW",
                      "actions": [],
                      "resources": [],
                      "condition": {
                        "type": "unknown",
                        "operator": "AND",
                        "conditions": []
                      }
                    }
                  ]
                }
                """;

        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize(json));

        assertTrue(ex.getPosition() >= 0);
        assertNotNull(ex.getNature());
    }

    @Test
    void deserializePositionIsIncludedInExceptionMessage() {
        PolicyParseException ex = assertThrows(PolicyParseException.class,
                () -> PolicyCodec.deserialize("{\"id\":\"p1\",\"name\":\"N\",\"statements\":[{\"effect\":\"BAD\",\"actions\":[],\"resources\":[],\"condition\":null}]}"));

        assertNotNull(ex.getMessage());
        assertTrue(ex.getMessage().contains(String.valueOf(ex.getPosition())),
                "message should contain position " + ex.getPosition() + ", got: " + ex.getMessage());
    }
}

package com.mycloud.core.policy;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * Composite Pattern: combines multiple {@link PolicyCondition}s with AND or OR logic.
 * Supports recursive nesting for complex ABAC expressions.
 */
public final class CompositeCondition implements PolicyCondition {

    /** Logical operator applied to the child conditions. */
    public enum Operator {
        /** All child conditions must be satisfied. */
        AND,
        /** At least one child condition must be satisfied. */
        OR
    }

    private final Operator operator;
    private final List<PolicyCondition> conditions;

    public CompositeCondition(Operator operator, List<PolicyCondition> conditions) {
        this.operator = Objects.requireNonNull(operator, "operator must not be null");
        this.conditions = Collections.unmodifiableList(
                List.copyOf(Objects.requireNonNull(conditions, "conditions must not be null")));
    }

    @Override
    public boolean evaluate(AuthorizationContext context) {
        return switch (operator) {
            case AND -> conditions.stream().allMatch(c -> c.evaluate(context));
            case OR  -> conditions.stream().anyMatch(c -> c.evaluate(context));
        };
    }

    public Operator getOperator() {
        return operator;
    }

    public List<PolicyCondition> getConditions() {
        return conditions;
    }
}

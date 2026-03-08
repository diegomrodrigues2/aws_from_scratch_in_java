package com.mycloud.core.policy;

import java.util.Collections;
import java.util.List;
import java.util.Objects;

/**
 * A named policy document containing one or more {@link PolicyStatement}s.
 * Policies are attached to principals or roles and evaluated by the PDP.
 */
public final class Policy {

    private final String id;
    private final String name;
    private final List<PolicyStatement> statements;

    public Policy(String id, String name, List<PolicyStatement> statements) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.statements = Collections.unmodifiableList(
                List.copyOf(Objects.requireNonNull(statements, "statements must not be null")));
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public List<PolicyStatement> getStatements() {
        return statements;
    }
}

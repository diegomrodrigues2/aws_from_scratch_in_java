package com.mycloud.core.identity;

import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Human identity authenticated within an {@link Account}.
 * Supports ABAC via arbitrary string attributes.
 */
public class User implements Principal {

    private final String id;
    private final String accountId;
    private final String orgId;
    private final Set<String> roles;
    private final Map<String, String> attributes; // for ABAC

    public User(String id, String accountId, String orgId,
                Set<String> roles, Map<String, String> attributes) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.orgId = Objects.requireNonNull(orgId, "orgId must not be null");
        this.roles = Collections.unmodifiableSet(new HashSet<>(
                Objects.requireNonNull(roles, "roles must not be null")));
        this.attributes = Collections.unmodifiableMap(new HashMap<>(
                Objects.requireNonNull(attributes, "attributes must not be null")));
    }

    @Override
    public String getId() {
        return id;
    }

    @Override
    public String getAccountId() {
        return accountId;
    }

    @Override
    public String getOrgId() {
        return orgId;
    }

    @Override
    public Set<String> getRoles() {
        return roles;
    }

    public Map<String, String> getAttributes() {
        return attributes;
    }
}

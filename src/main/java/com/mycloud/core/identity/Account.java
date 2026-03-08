package com.mycloud.core.identity;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Logical isolation unit within an {@link Organization}.
 * Contains users, service principals, and resources.
 */
public class Account {

    private final String id;
    private final String orgId;
    private final String tier; // "free", "standard", "premium"
    private final Map<String, Principal> principals;

    public Account(String id, String orgId, String tier) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.orgId = Objects.requireNonNull(orgId, "orgId must not be null");
        this.tier = Objects.requireNonNull(tier, "tier must not be null");
        this.principals = new HashMap<>();
    }

    public String getId() {
        return id;
    }

    public String getOrgId() {
        return orgId;
    }

    public String getTier() {
        return tier;
    }

    /** Returns an unmodifiable view of the principals in this account. */
    public Map<String, Principal> getPrincipals() {
        return Collections.unmodifiableMap(principals);
    }

    public void addPrincipal(Principal principal) {
        Objects.requireNonNull(principal, "principal must not be null");
        principals.put(principal.getId(), principal);
    }
}

package com.mycloud.core.identity;

import java.util.Objects;

/**
 * Immutable Uniform Resource Name identifying any resource in the cloud.
 * Format: urn:mycloud:<org-id>:<account-id>:<resource-type>:<resource-id>
 */
public final class URN {

    private final String orgId;
    private final String accountId;
    private final String resourceType;
    private final String resourceId;

    public URN(String orgId, String accountId, String resourceType, String resourceId) {
        this.orgId = Objects.requireNonNull(orgId, "orgId must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.resourceType = Objects.requireNonNull(resourceType, "resourceType must not be null");
        this.resourceId = Objects.requireNonNull(resourceId, "resourceId must not be null");
    }

    public String getOrgId() {
        return orgId;
    }

    public String getAccountId() {
        return accountId;
    }

    public String getResourceType() {
        return resourceType;
    }

    public String getResourceId() {
        return resourceId;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof URN other)) return false;
        return Objects.equals(orgId, other.orgId)
                && Objects.equals(accountId, other.accountId)
                && Objects.equals(resourceType, other.resourceType)
                && Objects.equals(resourceId, other.resourceId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(orgId, accountId, resourceType, resourceId);
    }

    @Override
    public String toString() {
        return URNCodec.format(this);
    }
}

package com.mycloud.core.identity;

import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

/**
 * Machine/service identity within an {@link Account}, used for machine-to-machine communication.
 * Authenticates via client_id / client_secret (stored as a hash).
 */
public class ServicePrincipal implements Principal {

    private final String id;
    private final String accountId;
    private final String orgId;
    private final String clientId;
    private final String clientSecretHash;
    private final Set<String> roles;

    public ServicePrincipal(String id, String accountId, String orgId,
                            String clientId, String clientSecretHash, Set<String> roles) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.accountId = Objects.requireNonNull(accountId, "accountId must not be null");
        this.orgId = Objects.requireNonNull(orgId, "orgId must not be null");
        this.clientId = Objects.requireNonNull(clientId, "clientId must not be null");
        this.clientSecretHash = Objects.requireNonNull(clientSecretHash, "clientSecretHash must not be null");
        this.roles = Collections.unmodifiableSet(new HashSet<>(
                Objects.requireNonNull(roles, "roles must not be null")));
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

    public String getClientId() {
        return clientId;
    }

    public String getClientSecretHash() {
        return clientSecretHash;
    }
}

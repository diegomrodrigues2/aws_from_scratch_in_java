package com.mycloud.core.resource;

import com.mycloud.core.identity.Account;
import com.mycloud.core.identity.Organization;
import com.mycloud.core.identity.URN;

import java.util.Objects;

/**
 * Abstract base class for every resource managed in the cloud.
 * <p>
 * Every instance starts in {@link ResourceState#PROVISIONING} (Req 9.5).
 * The URN, Organization and Account references are immutable (Req 1.2).
 * State transitions are controlled exclusively by {@link ResourceStateMachine}.
 */
public abstract class CloudResource {

    private final URN urn;
    private final Organization organization;
    private final Account account;
    private volatile ResourceState state;

    protected CloudResource(URN urn, Organization organization, Account account) {
        this.urn = Objects.requireNonNull(urn, "urn must not be null");
        this.organization = Objects.requireNonNull(organization, "organization must not be null");
        this.account = Objects.requireNonNull(account, "account must not be null");
        this.state = ResourceState.PROVISIONING;
    }

    public URN getUrn() {
        return urn;
    }

    public Organization getOrganization() {
        return organization;
    }

    public Account getAccount() {
        return account;
    }

    public ResourceState getState() {
        return state;
    }

    /**
     * Updates the current state. Package-private so only {@link ResourceStateMachine}
     * can drive state changes.
     */
    void setState(ResourceState newState) {
        this.state = Objects.requireNonNull(newState, "newState must not be null");
    }
}

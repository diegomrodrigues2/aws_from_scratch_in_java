package com.mycloud.core.identity;

import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;

/**
 * Root entity of the identity hierarchy. Groups multiple {@link Account}s under a single tenant.
 */
public class Organization {

    private final String id;
    private final String name;
    private final Map<String, Account> accounts;

    public Organization(String id, String name) {
        this.id = Objects.requireNonNull(id, "id must not be null");
        this.name = Objects.requireNonNull(name, "name must not be null");
        this.accounts = new HashMap<>();
    }

    public String getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    /** Returns an unmodifiable view of the accounts in this organization. */
    public Map<String, Account> getAccounts() {
        return Collections.unmodifiableMap(accounts);
    }

    public void addAccount(Account account) {
        Objects.requireNonNull(account, "account must not be null");
        accounts.put(account.getId(), account);
    }
}

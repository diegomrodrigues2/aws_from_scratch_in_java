package com.mycloud.core.repository;

import com.mycloud.core.identity.Account;

import java.util.List;
import java.util.Optional;

/**
 * Persistence contract for {@link Account} entities.
 * Implementations may be backed by an in-memory store or a database.
 */
public interface AccountRepository {

    /** Returns the account with the given ID, or empty if not found. */
    Optional<Account> findById(String accountId);

    /** Returns all accounts belonging to the given organization. */
    List<Account> findByOrgId(String orgId);

    /** Persists an account. */
    void save(Account account);

    /** Removes the account with the given ID. */
    void delete(String accountId);
}

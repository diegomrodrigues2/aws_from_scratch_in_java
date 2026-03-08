package com.mycloud.core.repository;

import com.mycloud.core.identity.Account;

import java.util.List;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

/**
 * In-memory implementation of {@link AccountRepository}.
 * Thread-safe via {@link ConcurrentHashMap}.
 */
public final class InMemoryAccountRepository implements AccountRepository {

    private final ConcurrentHashMap<String, Account> accounts = new ConcurrentHashMap<>();

    @Override
    public Optional<Account> findById(String accountId) {
        return Optional.ofNullable(accounts.get(accountId));
    }

    @Override
    public List<Account> findByOrgId(String orgId) {
        return accounts.values().stream()
                .filter(a -> a.getOrgId().equals(orgId))
                .collect(Collectors.toList());
    }

    @Override
    public void save(Account account) {
        accounts.put(account.getId(), account);
    }

    @Override
    public void delete(String accountId) {
        accounts.remove(accountId);
    }
}

package com.mycloud.core.repository;

import com.mycloud.core.identity.User;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link UserRepository}.
 * Thread-safe via {@link ConcurrentHashMap}.
 */
public final class InMemoryUserRepository implements UserRepository {

    private final ConcurrentHashMap<String, User> users = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, String> passwordHashes = new ConcurrentHashMap<>();

    @Override
    public Optional<User> findById(String userId) {
        return Optional.ofNullable(users.get(userId));
    }

    @Override
    public Optional<String> findPasswordHash(String userId) {
        return Optional.ofNullable(passwordHashes.get(userId));
    }

    @Override
    public void save(User user, String passwordHash) {
        users.put(user.getId(), user);
        passwordHashes.put(user.getId(), passwordHash);
    }

    @Override
    public void delete(String userId) {
        users.remove(userId);
        passwordHashes.remove(userId);
    }
}

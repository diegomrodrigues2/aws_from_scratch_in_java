package com.mycloud.core.repository;

import com.mycloud.core.identity.User;

import java.util.Optional;

/**
 * Persistence contract for {@link User} identities and their credentials.
 * Implementations may be backed by an in-memory store or a database.
 */
public interface UserRepository {

    /** Returns the user with the given ID, or empty if not found. */
    Optional<User> findById(String userId);

    /** Returns the stored SHA-256 password hash for the given user ID, or empty if not found. */
    Optional<String> findPasswordHash(String userId);

    /** Persists a user and their associated password hash. */
    void save(User user, String passwordHash);

    /** Removes the user and their credentials. */
    void delete(String userId);
}

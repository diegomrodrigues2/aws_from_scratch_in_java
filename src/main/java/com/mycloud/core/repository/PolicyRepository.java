package com.mycloud.core.repository;

import com.mycloud.core.policy.Policy;

import java.util.Optional;
import java.util.Set;

/**
 * Persistence contract for {@link Policy} documents and their assignments.
 * Implementations may be backed by an in-memory store or a database.
 */
public interface PolicyRepository {

    /** Returns the policy with the given ID, or empty if not found. */
    Optional<Policy> findById(String policyId);

    /** Returns all policies attached directly to the given principal ID. */
    Set<Policy> findByPrincipalId(String principalId);

    /** Returns all policies attached to the given role name. */
    Set<Policy> findByRole(String role);

    /** Persists a policy. */
    void save(Policy policy);

    /** Attaches a policy to a principal ID. */
    void attachToPrincipal(String policyId, String principalId);

    /** Attaches a policy to a role name. */
    void attachToRole(String policyId, String role);

    /** Removes the policy with the given ID and all its attachments. */
    void delete(String policyId);
}

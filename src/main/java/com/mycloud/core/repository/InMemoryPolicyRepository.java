package com.mycloud.core.repository;

import com.mycloud.core.policy.Policy;

import java.util.Collections;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * In-memory implementation of {@link PolicyRepository}.
 * Thread-safe via {@link ConcurrentHashMap}.
 */
public final class InMemoryPolicyRepository implements PolicyRepository {

    private final ConcurrentHashMap<String, Policy> policies = new ConcurrentHashMap<>();

    /** principalId → set of policy IDs */
    private final ConcurrentHashMap<String, Set<String>> principalAttachments = new ConcurrentHashMap<>();

    /** role → set of policy IDs */
    private final ConcurrentHashMap<String, Set<String>> roleAttachments = new ConcurrentHashMap<>();

    @Override
    public Optional<Policy> findById(String policyId) {
        return Optional.ofNullable(policies.get(policyId));
    }

    @Override
    public Set<Policy> findByPrincipalId(String principalId) {
        return resolve(principalAttachments.getOrDefault(principalId, Collections.emptySet()));
    }

    @Override
    public Set<Policy> findByRole(String role) {
        return resolve(roleAttachments.getOrDefault(role, Collections.emptySet()));
    }

    @Override
    public void save(Policy policy) {
        policies.put(policy.getId(), policy);
    }

    @Override
    public void attachToPrincipal(String policyId, String principalId) {
        principalAttachments.computeIfAbsent(principalId, k -> ConcurrentHashMap.newKeySet())
                .add(policyId);
    }

    @Override
    public void attachToRole(String policyId, String role) {
        roleAttachments.computeIfAbsent(role, k -> ConcurrentHashMap.newKeySet())
                .add(policyId);
    }

    @Override
    public void delete(String policyId) {
        policies.remove(policyId);
        principalAttachments.values().forEach(ids -> ids.remove(policyId));
        roleAttachments.values().forEach(ids -> ids.remove(policyId));
    }

    private Set<Policy> resolve(Set<String> policyIds) {
        Set<Policy> result = new HashSet<>();
        for (String id : policyIds) {
            Policy p = policies.get(id);
            if (p != null) {
                result.add(p);
            }
        }
        return Collections.unmodifiableSet(result);
    }
}

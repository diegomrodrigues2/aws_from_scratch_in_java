package com.mycloud.compute.admission;

import com.mycloud.lock.LockManager;
import com.mycloud.lock.LockResult;

import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Stores and looks up idempotency records indexed by (accountId, region, clientToken).
 *
 * <p>Provides O(1) lookup via a composite key hash map and lazy expiry of stale records.
 * Integrates with {@link LockManager} to prevent concurrent processing of the same
 * ClientToken (requirement 1.11, 1.12).
 *
 * <p>Requirements: 1.1, 1.11, 1.12
 */
public final class IdempotencyStore {

    /** Default TTL for idempotency records: 24 hours in milliseconds. */
    public static final long DEFAULT_TTL_MS = 24L * 60 * 60 * 1000;

    /** Lock duration while a request is being processed: 30 seconds. */
    private static final long PROCESSING_LOCK_MS = 30_000L;

    private static final String LOCK_HOLDER = "admission-service";

    private final Map<String, IdempotencyRecord> store = new ConcurrentHashMap<>();
    private final LockManager lockManager;
    private final long ttlMs;

    /**
     * Creates an IdempotencyStore with a custom TTL.
     *
     * @param lockManager used to prevent concurrent processing of the same ClientToken
     * @param ttlMs       how long records are retained (milliseconds)
     */
    public IdempotencyStore(LockManager lockManager, long ttlMs) {
        this.lockManager = Objects.requireNonNull(lockManager, "lockManager must not be null");
        this.ttlMs = ttlMs;
    }

    /**
     * Creates an IdempotencyStore with the default 24-hour TTL.
     *
     * @param lockManager used to prevent concurrent processing of the same ClientToken
     */
    public IdempotencyStore(LockManager lockManager) {
        this(lockManager, DEFAULT_TTL_MS);
    }

    /**
     * Looks up an existing, non-expired record for the given scope.
     *
     * @param accountId   account scope
     * @param region      region scope
     * @param clientToken client-supplied idempotency token
     * @return the record if present and not expired, otherwise empty
     */
    public Optional<IdempotencyRecord> find(String accountId, String region, String clientToken) {
        String key = compositeKey(accountId, region, clientToken);
        IdempotencyRecord record = store.get(key);
        if (record == null) {
            return Optional.empty();
        }
        if (record.isExpired()) {
            store.remove(key);
            return Optional.empty();
        }
        return Optional.of(record);
    }

    /**
     * Persists a new idempotency record.
     *
     * @param accountId   account scope
     * @param region      region scope
     * @param clientToken client-supplied idempotency token
     * @param payloadHash canonical hash of the request payload
     * @param resultJson  serialized result to return on duplicate requests
     */
    public void save(String accountId, String region, String clientToken,
                     String payloadHash, String resultJson) {
        long now = System.currentTimeMillis();
        IdempotencyRecord record = new IdempotencyRecord(
                accountId, region, clientToken, payloadHash, resultJson, now, now + ttlMs);
        store.put(compositeKey(accountId, region, clientToken), record);
    }

    /**
     * Attempts to acquire a processing lock for the given ClientToken scope.
     * Prevents two concurrent requests with the same token from racing.
     *
     * @param accountId   account scope
     * @param region      region scope
     * @param clientToken client-supplied idempotency token
     * @return the lock result; check {@link LockResult#acquired()} before proceeding
     */
    public LockResult acquireProcessingLock(String accountId, String region, String clientToken) {
        String lockKey = "idempotency:" + accountId + ":" + region + ":" + clientToken;
        return lockManager.acquire(lockKey, LOCK_HOLDER, PROCESSING_LOCK_MS);
    }

    /**
     * Releases the processing lock for the given ClientToken scope.
     *
     * @param accountId   account scope
     * @param region      region scope
     * @param clientToken client-supplied idempotency token
     */
    public void releaseProcessingLock(String accountId, String region, String clientToken) {
        String lockKey = "idempotency:" + accountId + ":" + region + ":" + clientToken;
        lockManager.release(lockKey, LOCK_HOLDER);
    }

    /** Builds the composite key used for O(1) lookup. */
    private String compositeKey(String accountId, String region, String clientToken) {
        return accountId + ":" + region + ":" + clientToken;
    }
}

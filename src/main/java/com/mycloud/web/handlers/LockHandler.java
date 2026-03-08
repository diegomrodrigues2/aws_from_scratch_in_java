package com.mycloud.web.handlers;

import com.mycloud.lock.Lease;
import com.mycloud.lock.repository.LockRepository;
import com.mycloud.service.DataPlane;
import com.mycloud.web.HandlerTemplate;
import com.mycloud.web.LockNotFoundException;
import com.mycloud.web.ValidationException;
import com.sun.net.httpserver.HttpExchange;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * HTTP handler for Distributed Lock endpoints.
 *
 * <ul>
 *   <li>GET /api/locks/{lockKey} → lock state (holder, fencingToken, expiresAt, createdAt, isExpired)</li>
 * </ul>
 *
 * <p>Validates: Requirements 8.1, 8.2, 8.3
 */
public final class LockHandler extends HandlerTemplate {

    private final DataPlane dataPlane;
    private final LockRepository lockRepository;

    public LockHandler(DataPlane dataPlane, LockRepository lockRepository) {
        this.dataPlane = dataPlane;
        this.lockRepository = lockRepository;
    }

    @Override
    protected Set<String> supportedMethods() {
        return Set.of("GET");
    }

    @Override
    protected void validate(Map<String, String> params) throws ValidationException {
        // No additional validation needed
    }

    @Override
    protected Object execute(Map<String, String> params, HttpExchange exchange) throws Exception {
        // path[0]="api", path[1]="locks", path[2]=lockKey
        String lockKey = params.get("path[2]");

        if (lockKey == null) {
            throw new ValidationException("Lock key is required");
        }

        Optional<Lease> lease = lockRepository.findByKey(lockKey);
        if (lease.isEmpty()) {
            throw new LockNotFoundException(lockKey);
        }

        return buildLockResponse(lockKey, lease.get());
    }

    // -------------------------------------------------------------------------
    // Private helpers
    // -------------------------------------------------------------------------

    private static Map<String, Object> buildLockResponse(String lockKey, Lease lease) {
        Map<String, Object> lock = new LinkedHashMap<>();
        lock.put("LockKey", lockKey);
        lock.put("Holder", lease.getHolderId());
        lock.put("FencingToken", lease.getFencingToken().getValue());
        lock.put("ExpiresAt", Instant.ofEpochMilli(lease.getExpiresAt()).toString());
        lock.put("CreatedAt", Instant.ofEpochMilli(lease.getCreatedAt()).toString());
        lock.put("IsExpired", lease.isExpired());

        Map<String, Object> result = new LinkedHashMap<>();
        result.put("Lock", lock);
        return result;
    }
}

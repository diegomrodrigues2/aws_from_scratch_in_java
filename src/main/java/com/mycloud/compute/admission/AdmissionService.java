package com.mycloud.compute.admission;

import com.mycloud.compute.instance.InstanceId;
import com.mycloud.compute.repository.ImageRepository;
import com.mycloud.compute.repository.InstanceTypeRepository;
import com.mycloud.compute.repository.LaunchRequestRepository;
import com.mycloud.vpc.repository.SubnetRepository;
import com.mycloud.core.identity.Principal;
import com.mycloud.core.identity.URN;
import com.mycloud.lock.LockResult;
import com.mycloud.security.iam.AccessDeniedException;
import com.mycloud.security.iam.AuthorizationRequest;
import com.mycloud.security.iam.PolicyEnforcementPoint;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;

/**
 * Validates and admits RunInstances requests, enforcing idempotency, authorization,
 * and parameter correctness before any side effects occur.
 *
 * <h2>Admission flow</h2>
 * <ol>
 *   <li>Acquire processing lock for the ClientToken to prevent concurrent duplicates.</li>
 *   <li>Check idempotency store — return cached result if token already processed.</li>
 *   <li>Enforce authorization via PEP/PDP.</li>
 *   <li>Validate parameters (InstanceType, Image, Subnet).</li>
 *   <li>Persist the {@link LaunchRequest} as an immutable intent.</li>
 *   <li>Store idempotency record and release lock.</li>
 * </ol>
 *
 * <p>Requirements: 1.1, 1.2, 1.3, 1.4, 1.5, 1.10
 */
public final class AdmissionService {

    private static final String ORG_ID = "mycloud";

    private final IdempotencyStore idempotencyStore;
    private final LaunchRequestRepository launchRequestRepository;
    private final InstanceTypeRepository instanceTypeRepository;
    private final ImageRepository imageRepository;
    private final SubnetRepository subnetRepository;
    private final PolicyEnforcementPoint pep;

    public AdmissionService(
            IdempotencyStore idempotencyStore,
            LaunchRequestRepository launchRequestRepository,
            InstanceTypeRepository instanceTypeRepository,
            ImageRepository imageRepository,
            SubnetRepository subnetRepository,
            PolicyEnforcementPoint pep) {
        this.idempotencyStore = Objects.requireNonNull(idempotencyStore, "idempotencyStore must not be null");
        this.launchRequestRepository = Objects.requireNonNull(launchRequestRepository, "launchRequestRepository must not be null");
        this.instanceTypeRepository = Objects.requireNonNull(instanceTypeRepository, "instanceTypeRepository must not be null");
        this.imageRepository = Objects.requireNonNull(imageRepository, "imageRepository must not be null");
        this.subnetRepository = Objects.requireNonNull(subnetRepository, "subnetRepository must not be null");
        this.pep = Objects.requireNonNull(pep, "pep must not be null");
    }

    /**
     * Admits a RunInstances request.
     *
     * @param request   the launch request to admit
     * @param principal the authenticated caller
     * @return the admission result with persisted request and allocated instance IDs
     * @throws IdempotentParameterMismatchException if the ClientToken exists with a different payload
     * @throws AdmissionException                   if parameters are invalid
     * @throws AccessDeniedException                if the caller is not authorized
     */
    public AdmissionResult admit(LaunchRequest request, Principal principal)
            throws IdempotentParameterMismatchException, AdmissionException, AccessDeniedException {

        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(principal, "principal must not be null");

        // Step 1: acquire processing lock to prevent concurrent duplicate processing
        LockResult lock = idempotencyStore.acquireProcessingLock(
                request.accountId(), request.region(), request.clientToken());

        if (!lock.acquired()) {
            // Another thread is processing the same token — treat as duplicate in progress
            throw new AdmissionException(
                    "ClientToken '" + request.clientToken() + "' is currently being processed. Retry shortly.");
        }

        try {
            // Step 2: check idempotency store
            Optional<IdempotencyRecord> existing = idempotencyStore.find(
                    request.accountId(), request.region(), request.clientToken());

            if (existing.isPresent()) {
                IdempotencyRecord record = existing.get();
                if (!record.payloadHash().equals(request.payloadHash())) {
                    throw new IdempotentParameterMismatchException(request.clientToken());
                }
                // Same payload — return cached result (requirement 1.2)
                return deserializeCachedResult(record, request);
            }

            // Step 3: enforce authorization via PEP/PDP (requirement 1.5)
            enforceAuthorization(principal, request);

            // Step 4: validate parameters (requirement 1.10)
            validateParameters(request);

            // Step 5: persist LaunchRequest as immutable intent before side effects (requirement 1.4)
            launchRequestRepository.save(request);

            // Step 6: allocate instance IDs (one per requested count)
            List<String> instanceIds = allocateInstanceIds(request.minCount());

            // Step 7: store idempotency record
            String resultJson = buildResultJson(instanceIds);
            idempotencyStore.save(
                    request.accountId(), request.region(), request.clientToken(),
                    request.payloadHash(), resultJson);

            return new AdmissionResult(request, instanceIds, false);

        } finally {
            idempotencyStore.releaseProcessingLock(
                    request.accountId(), request.region(), request.clientToken());
        }
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private void enforceAuthorization(Principal principal, LaunchRequest request)
            throws AccessDeniedException {
        URN resource = new URN(ORG_ID, request.accountId(), "compute:instance", "*");
        AuthorizationRequest authReq = new AuthorizationRequest(
                principal,
                "compute:RunInstances",
                resource,
                Map.of("region", request.region()));
        pep.enforce(authReq);
    }

    private void validateParameters(LaunchRequest request) throws AdmissionException {
        // Validate InstanceType exists
        if (instanceTypeRepository.findById(request.instanceTypeId()).isEmpty()) {
            throw new AdmissionException(
                    "Invalid parameter 'instanceTypeId': instance type '"
                            + request.instanceTypeId() + "' does not exist.");
        }

        // Validate Image exists
        if (imageRepository.findById(request.imageId()).isEmpty()) {
            throw new AdmissionException(
                    "Invalid parameter 'imageId': image '"
                            + request.imageId() + "' does not exist or is unavailable.");
        }

        // Validate Subnet exists
        if (subnetRepository.findById(request.subnetId()).isEmpty()) {
            throw new AdmissionException(
                    "Invalid parameter 'subnetId': subnet '"
                            + request.subnetId() + "' does not exist.");
        }

        // Validate count bounds
        if (request.minCount() < 1) {
            throw new AdmissionException(
                    "Invalid parameter 'minCount': must be at least 1, got " + request.minCount() + ".");
        }
        if (request.maxCount() < request.minCount()) {
            throw new AdmissionException(
                    "Invalid parameter 'maxCount': must be >= minCount (" + request.minCount()
                            + "), got " + request.maxCount() + ".");
        }
    }

    private List<String> allocateInstanceIds(int count) {
        List<String> ids = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            ids.add(InstanceId.generate().getValue());
        }
        return ids;
    }

    /** Minimal JSON serialization for the cached result. */
    private String buildResultJson(List<String> instanceIds) {
        StringBuilder sb = new StringBuilder("{\"instanceIds\":[");
        for (int i = 0; i < instanceIds.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append("\"").append(instanceIds.get(i)).append("\"");
        }
        sb.append("]}");
        return sb.toString();
    }

    /** Reconstructs an AdmissionResult from a cached idempotency record. */
    private AdmissionResult deserializeCachedResult(IdempotencyRecord record, LaunchRequest request) {
        // Parse the minimal JSON: {"instanceIds":["i-xxx","i-yyy"]}
        String json = record.resultJson();
        List<String> ids = new ArrayList<>();
        int start = json.indexOf('[');
        int end = json.lastIndexOf(']');
        if (start >= 0 && end > start) {
            String inner = json.substring(start + 1, end).trim();
            if (!inner.isEmpty()) {
                for (String part : inner.split(",")) {
                    String id = part.trim().replace("\"", "");
                    if (!id.isEmpty()) {
                        ids.add(id);
                    }
                }
            }
        }
        // Retrieve the original persisted request if available, otherwise use the incoming one
        LaunchRequest original = launchRequestRepository.findById(request.requestId())
                .orElse(request);
        return new AdmissionResult(original, ids, true);
    }
}

package com.mycloud.dynamodb.consensus;

import java.util.Objects;

/**
 * Value object representing the outcome of a leader election attempt.
 *
 * <p>On success, {@code electedLeaderId} and {@code leaseExpiresAt} are populated.
 * On failure, {@code reason} explains why no leader could be elected.
 *
 * Requirements: 7.1, 7.2, 7.3
 */
public final class ElectionResult {

    private final String replicationGroupId;
    private final String electedLeaderId;
    private final long leaseExpiresAt;
    private final boolean success;
    private final String reason;

    private ElectionResult(String replicationGroupId, String electedLeaderId,
                           long leaseExpiresAt, boolean success, String reason) {
        this.replicationGroupId = Objects.requireNonNull(replicationGroupId,
                "replicationGroupId must not be null");
        this.electedLeaderId = electedLeaderId;
        this.leaseExpiresAt = leaseExpiresAt;
        this.success = success;
        this.reason = reason;
    }

    /** Creates a successful election result. */
    public static ElectionResult success(String replicationGroupId, String electedLeaderId,
                                         long leaseExpiresAt) {
        Objects.requireNonNull(electedLeaderId, "electedLeaderId must not be null");
        return new ElectionResult(replicationGroupId, electedLeaderId, leaseExpiresAt, true, null);
    }

    /** Creates a failed election result with an explanatory reason. */
    public static ElectionResult failure(String replicationGroupId, String reason) {
        Objects.requireNonNull(reason, "reason must not be null");
        return new ElectionResult(replicationGroupId, null, 0L, false, reason);
    }

    public String getReplicationGroupId() { return replicationGroupId; }

    /** The ID of the elected leader replica; {@code null} if election failed. */
    public String getElectedLeaderId() { return electedLeaderId; }

    /** Epoch millis when the lease expires; 0 if election failed. */
    public long getLeaseExpiresAt() { return leaseExpiresAt; }

    public boolean isSuccess() { return success; }

    /** Human-readable reason for failure; {@code null} if election succeeded. */
    public String getReason() { return reason; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ElectionResult)) return false;
        ElectionResult that = (ElectionResult) o;
        return leaseExpiresAt == that.leaseExpiresAt
                && success == that.success
                && Objects.equals(replicationGroupId, that.replicationGroupId)
                && Objects.equals(electedLeaderId, that.electedLeaderId)
                && Objects.equals(reason, that.reason);
    }

    @Override
    public int hashCode() {
        return Objects.hash(replicationGroupId, electedLeaderId, leaseExpiresAt, success, reason);
    }

    @Override
    public String toString() {
        return "ElectionResult{replicationGroupId='" + replicationGroupId
                + "', success=" + success
                + ", electedLeaderId='" + electedLeaderId
                + "', leaseExpiresAt=" + leaseExpiresAt
                + ", reason='" + reason + "'}";
    }
}

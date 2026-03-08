package com.mycloud.dynamodb.admin;

import java.util.Objects;

/**
 * Value object representing the outcome of a partition split operation.
 *
 * <p>Use the static factories {@link #success} and {@link #failure} to construct instances.
 *
 * <p>Requisitos: 13.4, 13.5, 13.9
 */
public class SplitResult {

    private final boolean success;
    private final String parentPartitionId;
    private final String childPartitionId1;
    private final String childPartitionId2;
    private final long splitPoint;
    private final String errorMessage;

    private SplitResult(boolean success, String parentPartitionId,
                        String childPartitionId1, String childPartitionId2,
                        long splitPoint, String errorMessage) {
        this.success = success;
        this.parentPartitionId = parentPartitionId;
        this.childPartitionId1 = childPartitionId1;
        this.childPartitionId2 = childPartitionId2;
        this.splitPoint = splitPoint;
        this.errorMessage = errorMessage;
    }

    /**
     * Creates a successful split result.
     *
     * @param parentPartitionId  the ID of the partition that was split
     * @param childPartitionId1  the ID of the first child partition (lower key range)
     * @param childPartitionId2  the ID of the second child partition (upper key range)
     * @param splitPoint         the hash boundary between the two child partitions
     */
    public static SplitResult success(String parentPartitionId,
                                      String childPartitionId1,
                                      String childPartitionId2,
                                      long splitPoint) {
        Objects.requireNonNull(parentPartitionId, "parentPartitionId must not be null");
        Objects.requireNonNull(childPartitionId1, "childPartitionId1 must not be null");
        Objects.requireNonNull(childPartitionId2, "childPartitionId2 must not be null");
        return new SplitResult(true, parentPartitionId, childPartitionId1,
                childPartitionId2, splitPoint, null);
    }

    /**
     * Creates a failed split result.
     *
     * @param parentPartitionId the ID of the partition that failed to split
     * @param errorMessage      human-readable description of the failure
     */
    public static SplitResult failure(String parentPartitionId, String errorMessage) {
        Objects.requireNonNull(parentPartitionId, "parentPartitionId must not be null");
        return new SplitResult(false, parentPartitionId, null, null, 0L, errorMessage);
    }

    public boolean isSuccess() {
        return success;
    }

    public String getParentPartitionId() {
        return parentPartitionId;
    }

    /** Returns the first child partition ID, or {@code null} if the split failed. */
    public String getChildPartitionId1() {
        return childPartitionId1;
    }

    /** Returns the second child partition ID, or {@code null} if the split failed. */
    public String getChildPartitionId2() {
        return childPartitionId2;
    }

    /** Returns the split-point hash, or {@code 0} if the split failed. */
    public long getSplitPoint() {
        return splitPoint;
    }

    /** Returns the error message, or {@code null} if the split succeeded. */
    public String getErrorMessage() {
        return errorMessage;
    }

    @Override
    public String toString() {
        if (success) {
            return "SplitResult{success, parent=" + parentPartitionId
                    + ", child1=" + childPartitionId1
                    + ", child2=" + childPartitionId2
                    + ", splitPoint=" + splitPoint + "}";
        }
        return "SplitResult{failure, parent=" + parentPartitionId
                + ", error=" + errorMessage + "}";
    }
}

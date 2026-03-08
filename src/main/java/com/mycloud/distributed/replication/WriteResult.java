package com.mycloud.distributed.replication;

/**
 * Immutable result of a replication write operation.
 *
 * @param success       whether the write met the required confirmation threshold
 * @param confirmations number of replicas that confirmed the write
 * @param required      minimum confirmations required for success
 */
public record WriteResult(boolean success, int confirmations, int required) {

    public WriteResult {
        if (confirmations < 0) {
            throw new IllegalArgumentException("confirmations must be >= 0");
        }
        if (required <= 0) {
            throw new IllegalArgumentException("required must be > 0");
        }
    }
}

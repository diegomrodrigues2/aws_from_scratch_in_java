package com.mycloud.compute.admission;

/**
 * Thrown when a RunInstances request arrives with a ClientToken that already exists
 * but with a different payload hash, violating idempotency semantics.
 *
 * <p>Requirements: 1.3
 */
public class IdempotentParameterMismatchException extends Exception {

    public IdempotentParameterMismatchException(String clientToken) {
        super("ClientToken '" + clientToken
                + "' already exists with a different payload. "
                + "Idempotent requests must use identical parameters.");
    }
}

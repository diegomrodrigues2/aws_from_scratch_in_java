package com.mycloud.compute.vmm;

/**
 * Base exception for VMM provider errors.
 * Use {@link #isTransient()} to determine if the operation can be retried.
 */
public class VMMException extends RuntimeException {

    private final boolean transient_;

    public VMMException(String message, boolean isTransient) {
        super(message);
        this.transient_ = isTransient;
    }

    public VMMException(String message, Throwable cause, boolean isTransient) {
        super(message, cause);
        this.transient_ = isTransient;
    }

    /** Returns true if the error is transient and the operation may be retried. */
    public boolean isTransient() {
        return transient_;
    }
}

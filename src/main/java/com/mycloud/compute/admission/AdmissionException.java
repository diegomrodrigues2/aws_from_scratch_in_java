package com.mycloud.compute.admission;

/**
 * Thrown when a RunInstances request fails validation in the {@link AdmissionService}.
 * Carries a human-readable description of the invalid parameter and the reason.
 *
 * <p>Requirements: 1.10
 */
public class AdmissionException extends Exception {

    public AdmissionException(String message) {
        super(message);
    }
}

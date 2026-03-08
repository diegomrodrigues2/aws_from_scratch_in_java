package com.mycloud.web;

/**
 * Thrown when the requested IAM policy does not exist.
 */
public class PolicyNotFoundException extends NotFoundException {

    public PolicyNotFoundException(String policyId) {
        super("PolicyNotFoundException", "Policy '" + policyId + "' not found");
    }
}

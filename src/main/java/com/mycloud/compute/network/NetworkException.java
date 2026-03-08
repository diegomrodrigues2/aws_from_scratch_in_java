package com.mycloud.compute.network;

/**
 * Checked exception thrown when a network allocation or configuration operation fails.
 * Examples: duplicate IP allocation, subnet exhaustion, cross-VPC isolation violation.
 * Requirements: 5.1, 5.9
 */
public class NetworkException extends Exception {

    public NetworkException(String message) {
        super(message);
    }

    public NetworkException(String message, Throwable cause) {
        super(message, cause);
    }
}

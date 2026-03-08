package com.mycloud.compute.placement;

/**
 * Thrown when no host satisfies all hard placement constraints.
 * Requirements: 3.8
 */
public final class InsufficientCapacityException extends Exception {

    public InsufficientCapacityException(String message) {
        super(message);
    }
}

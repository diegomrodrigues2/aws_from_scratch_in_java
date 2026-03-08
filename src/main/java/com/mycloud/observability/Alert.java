package com.mycloud.observability;

/**
 * Represents an alert emitted when an SLO's error budget is exhausted.
 *
 * @param service   the service whose SLO was violated
 * @param sloName   human-readable name of the SLO (derived from the metric key)
 * @param message   descriptive message explaining the alert
 * @param timestamp epoch-millisecond timestamp when the alert was fired
 */
public record Alert(String service, String sloName, String message, long timestamp) {}

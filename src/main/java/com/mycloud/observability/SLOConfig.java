package com.mycloud.observability;

/**
 * Configuration for a Service Level Objective.
 *
 * <p>The {@code metric} field identifies which golden signal to evaluate, using
 * dot-notation: {@code latency.p95}, {@code errors.rate}, {@code traffic.rate},
 * {@code saturation.p99}.
 *
 * <p>The {@code target} is the threshold value (e.g. {@code 10.0} for 10 ms latency,
 * {@code 0.01} for a 1 % error rate).
 *
 * <p>The {@code windowMs} is the observation window in milliseconds over which
 * compliance is measured.
 */
public record SLOConfig(String metric, double target, long windowMs) {}

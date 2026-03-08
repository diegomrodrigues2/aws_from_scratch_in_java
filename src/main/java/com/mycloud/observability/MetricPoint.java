package com.mycloud.observability;

import java.util.Map;

/**
 * Immutable record representing a single measurement at a point in time.
 */
public record MetricPoint(String name, double value, long timestamp, Map<String, String> labels) {}

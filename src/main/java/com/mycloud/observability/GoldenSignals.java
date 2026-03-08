package com.mycloud.observability;

/**
 * Aggregates the four golden signals for a single service:
 * latency, traffic, errors, and saturation.
 */
public class GoldenSignals {

    private static final long DEFAULT_RETENTION_MS = 5 * 60 * 1000L; // 5 minutes

    private final TimeSeries latency;
    private final TimeSeries traffic;
    private final TimeSeries errors;
    private final TimeSeries saturation;

    public GoldenSignals(String serviceName) {
        this.latency    = new TimeSeries(serviceName + ".latency",    DEFAULT_RETENTION_MS);
        this.traffic    = new TimeSeries(serviceName + ".traffic",    DEFAULT_RETENTION_MS);
        this.errors     = new TimeSeries(serviceName + ".errors",     DEFAULT_RETENTION_MS);
        this.saturation = new TimeSeries(serviceName + ".saturation", DEFAULT_RETENTION_MS);
    }

    public TimeSeries getLatency()    { return latency; }
    public TimeSeries getTraffic()    { return traffic; }
    public TimeSeries getErrors()     { return errors; }
    public TimeSeries getSaturation() { return saturation; }
}

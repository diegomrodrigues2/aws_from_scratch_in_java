package com.mycloud.observability;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentLinkedDeque;

/**
 * Thread-safe time series that stores metric points with configurable retention.
 * Points older than retentionMs are evicted automatically on each record() call.
 */
public class TimeSeries {

    private final String name;
    private final ConcurrentLinkedDeque<MetricPoint> points;
    private final long retentionMs;

    public TimeSeries(String name, long retentionMs) {
        this.name = name;
        this.retentionMs = retentionMs;
        this.points = new ConcurrentLinkedDeque<>();
    }

    public String getName() {
        return name;
    }

    /** Records a new value and evicts stale points beyond the retention window. */
    public void record(double value, Map<String, String> labels) {
        long now = System.currentTimeMillis();
        points.addLast(new MetricPoint(name, value, now, labels));
        evictExpiredPoints(now);
    }

    /**
     * Returns the p-th percentile (p in [0,1]) of values within the last windowMs milliseconds.
     * Returns 0.0 if no points exist in the window.
     */
    public double percentile(double p, long windowMs) {
        List<Double> values = collectValuesInWindow(windowMs);
        if (values.isEmpty()) {
            return 0.0;
        }
        Collections.sort(values);
        int index = (int) Math.ceil(p * values.size()) - 1;
        index = Math.max(0, Math.min(index, values.size() - 1));
        return values.get(index);
    }

    /**
     * Returns the per-second rate of points recorded within the last windowMs milliseconds.
     * Returns 0.0 if no points exist in the window.
     */
    public double rate(long windowMs) {
        long count = countPointsInWindow(windowMs);
        if (count == 0) {
            return 0.0;
        }
        return count / (windowMs / 1000.0);
    }

    // --- private helpers ---

    private void evictExpiredPoints(long now) {
        long cutoff = now - retentionMs;
        while (!points.isEmpty() && points.peekFirst().timestamp() < cutoff) {
            points.pollFirst();
        }
    }

    private List<Double> collectValuesInWindow(long windowMs) {
        long cutoff = System.currentTimeMillis() - windowMs;
        List<Double> values = new ArrayList<>();
        for (MetricPoint point : points) {
            if (point.timestamp() >= cutoff) {
                values.add(point.value());
            }
        }
        return values;
    }

    private long countPointsInWindow(long windowMs) {
        long cutoff = System.currentTimeMillis() - windowMs;
        long count = 0;
        for (MetricPoint point : points) {
            if (point.timestamp() >= cutoff) {
                count++;
            }
        }
        return count;
    }
}

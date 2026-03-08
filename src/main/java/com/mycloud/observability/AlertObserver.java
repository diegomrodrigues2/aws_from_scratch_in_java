package com.mycloud.observability;

/**
 * Observer interface for receiving SLO budget-exhaustion alerts (Observer Pattern).
 *
 * <p>Implementations are registered with {@link SLOEvaluator} and notified whenever
 * an error budget reaches zero.
 */
public interface AlertObserver {

    /**
     * Called when an SLO's error budget has been exhausted.
     *
     * @param alert the alert containing service, SLO name, message and timestamp
     */
    void onAlert(Alert alert);
}

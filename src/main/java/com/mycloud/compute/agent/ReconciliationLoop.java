package com.mycloud.compute.agent;

/**
 * Template Method (GoF) for the HostAgent reconciliation loop.
 * Defines the algorithm skeleton; sub-steps are customizable by subclasses.
 *
 * Requirements: 7.2, 7.3, 7.4, 14.8
 */
public abstract class ReconciliationLoop {

    /**
     * Template method — defines the fixed order of reconciliation steps.
     * Skips reconciliation if the spec version is already applied (idempotency).
     *
     * @param desired the desired instance spec from the ControlPlane
     * @param current the last observed state (may be null on first reconciliation)
     */
    public final void reconcile(DesiredInstanceSpec desired, ObservedInstanceState current) {
        if (shouldSkip(desired, current)) {
            return;
        }
        prepare(desired);
        execute(desired, current);
        monitor(desired);
        report(desired);
    }

    /**
     * Idempotency check: skip if the spec version is already applied.
     * Requirement 7.4: HostAgent ignores spec with same version (no side effects).
     */
    protected boolean shouldSkip(DesiredInstanceSpec desired, ObservedInstanceState current) {
        return current != null && current.appliedVersion() >= desired.version();
    }

    /** Prepares local resources (disks, network) before execution. */
    protected abstract void prepare(DesiredInstanceSpec desired);

    /** Executes convergence (create/start/stop/terminate VM). */
    protected abstract void execute(DesiredInstanceSpec desired, ObservedInstanceState current);

    /** Monitors health after convergence. */
    protected abstract void monitor(DesiredInstanceSpec desired);

    /** Reports ObservedInstanceState back to the ControlPlane. */
    protected abstract void report(DesiredInstanceSpec desired);
}

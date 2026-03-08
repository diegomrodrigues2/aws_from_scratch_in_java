package com.mycloud.compute.vmm;

import net.jqwik.api.*;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Property-based tests for {@link ContainerVMMProvider} status mapping.
 *
 * <p>Covers:
 * <ul>
 *   <li>Property 6: CLI status string to VMStatus mapping (Req 8.2, 8.3, 8.4, 8.5, 8.6)</li>
 *   <li>Container-not-found returns TERMINATED (Req 8.7)</li>
 *   <li>Transient error propagation from getVMStatus (Req 8.8)</li>
 * </ul>
 */
// Feature: container-runtime-provider, Property 6: CLI status string to VMStatus mapping
class ContainerVMMProviderStatusMappingTest {

    // =========================================================================
    // Stub CLIExecutors
    // =========================================================================

    /**
     * A CLIExecutor stub that returns a fixed status string for any execute() call.
     */
    static class StatusReturningCLIExecutor extends CLIExecutor {
        private final String statusToReturn;

        StatusReturningCLIExecutor(String status) {
            super(new ContainerRuntimeConfig("finch", 30));
            this.statusToReturn = status;
        }

        @Override
        String execute(String... args) throws VMMException {
            return statusToReturn;
        }
    }

    /**
     * A CLIExecutor stub that throws a VMMException with a configurable transient flag.
     */
    static class ThrowingCLIExecutor extends CLIExecutor {
        private final String message;
        private final boolean transient_;

        ThrowingCLIExecutor(String message, boolean transient_) {
            super(new ContainerRuntimeConfig("finch", 30));
            this.message = message;
            this.transient_ = transient_;
        }

        @Override
        String execute(String... args) throws VMMException {
            throw new VMMException(message, transient_);
        }
    }

    // =========================================================================
    // Property 6: CLI status string to VMStatus mapping
    // Validates: Requirements 8.2, 8.3, 8.4, 8.5, 8.6
    // =========================================================================

    /**
     * For any known CLI status string, getVMStatus() should return the correct VMStatus.
     *
     * <p><b>Validates: Requirements 8.2, 8.3, 8.4, 8.5, 8.6</b>
     */
    @Property(tries = 100)
    void knownCliStatusMapsToCorrectVMStatus(@ForAll("knownCliStatuses") String cliStatus) {
        ContainerVMMProvider provider = new ContainerVMMProvider(new StatusReturningCLIExecutor(cliStatus));

        // Register a VM so getVMStatus can proceed past the registry check
        provider.createVM("test-instance", 1, 128, "alpine:latest");

        VMStatus result = provider.getVMStatus("test-instance");

        VMStatus expected = expectedVMStatus(cliStatus);
        assertEquals(expected, result,
                "CLI status '" + cliStatus + "' should map to " + expected);
    }

    // =========================================================================
    // Container-not-found returns TERMINATED (Req 8.7)
    // =========================================================================

    /**
     * When the inspect command fails with "no such container", getVMStatus() returns TERMINATED.
     *
     * <p><b>Validates: Requirement 8.7</b>
     */
    @Property(tries = 100)
    void containerNotFoundReturnsTerminated(@ForAll("instanceIds") String instanceId) {
        ThrowingCLIExecutor executor = new ThrowingCLIExecutor(
                "no such container: " + instanceId, false);
        ContainerVMMProvider provider = new ContainerVMMProvider(executor);

        // Pre-register the VM in the registry so getVMStatus doesn't throw for unknown instanceId
        // We use a separate recording executor for createVM, then swap to the throwing one
        // Instead, we directly call getVMStatus — the provider doesn't require VM in registry for getVMStatus
        VMStatus result = provider.getVMStatus(instanceId);

        assertEquals(VMStatus.TERMINATED, result,
                "Container-not-found error should return TERMINATED");
    }

    // =========================================================================
    // Transient error propagation (Req 8.8)
    // =========================================================================

    /**
     * When the inspect command throws a transient VMMException, getVMStatus() propagates it.
     *
     * <p><b>Validates: Requirement 8.8</b>
     */
    @Property(tries = 100)
    void transientInspectErrorPropagates(@ForAll("instanceIds") String instanceId) {
        ThrowingCLIExecutor executor = new ThrowingCLIExecutor(
                "connection refused", true);
        ContainerVMMProvider provider = new ContainerVMMProvider(executor);

        VMMException thrown = assertThrows(VMMException.class,
                () -> provider.getVMStatus(instanceId));

        assertTrue(thrown.isTransient(),
                "Transient CLI error from inspect should propagate as transient VMMException");
    }

    // =========================================================================
    // Arbitrary providers
    // =========================================================================

    /**
     * Generates known CLI status strings that the container runtime can return.
     */
    @Provide
    Arbitrary<String> knownCliStatuses() {
        return Arbitraries.of("running", "exited", "stopped", "created", "restarting", "paused");
    }

    /**
     * Generates valid container instance IDs: alphabetic strings of 1–20 characters.
     */
    @Provide
    Arbitrary<String> instanceIds() {
        return Arbitraries.strings()
                .alpha()
                .ofMinLength(1)
                .ofMaxLength(20);
    }

    // =========================================================================
    // Helpers
    // =========================================================================

    private VMStatus expectedVMStatus(String cliStatus) {
        return switch (cliStatus) {
            case "running" -> VMStatus.RUNNING;
            case "exited", "stopped", "paused" -> VMStatus.STOPPED;
            case "created" -> VMStatus.CREATING;
            case "restarting" -> VMStatus.REBOOTING;
            default -> throw new IllegalArgumentException("Unexpected CLI status: " + cliStatus);
        };
    }
}

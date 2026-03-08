package com.mycloud.compute.vmm;

/**
 * Immutable configuration for the container runtime provider.
 *
 * Holds the CLI binary name (e.g. "finch" or "nerdctl") and the
 * command timeout used by {@link CLIExecutor}.
 */
public final class ContainerRuntimeConfig {

    private final String cliBinary;
    private final int timeoutSeconds;

    /**
     * Creates a config with the specified CLI binary and timeout.
     *
     * @param cliBinary      the container CLI binary name; must be non-null and non-blank
     * @param timeoutSeconds command timeout in seconds
     * @throws IllegalArgumentException if {@code cliBinary} is null or blank
     */
    public ContainerRuntimeConfig(String cliBinary, int timeoutSeconds) {
        if (cliBinary == null || cliBinary.isBlank()) {
            throw new IllegalArgumentException("cliBinary must be non-null and non-blank");
        }
        this.cliBinary = cliBinary;
        this.timeoutSeconds = timeoutSeconds;
    }

    /** Creates a config with defaults: cliBinary="finch", timeoutSeconds=30. */
    public ContainerRuntimeConfig() {
        this("finch", 30);
    }

    /** Returns the container CLI binary name. */
    public String cliBinary() {
        return cliBinary;
    }

    /** Returns the command timeout in seconds. */
    public int timeoutSeconds() {
        return timeoutSeconds;
    }
}

package com.mycloud.compute.vmm;

/**
 * Concrete Abstract Factory that creates the Container VMM family of objects.
 *
 * <p>On {@link #createProvider()}, executes {@code <cli> info} to verify the container
 * runtime is reachable before returning a {@link ContainerVMMProvider}. Throws a
 * {@link VMMException} if the runtime is unavailable.
 *
 * <p>Requirements: 9.1, 10.1, 14.1, 14.2
 */
public class ContainerVMMProviderFactory implements VMMProviderFactory {

    private final CLIExecutor cliExecutor;

    /** Creates a factory with the default {@link ContainerRuntimeConfig} (finch, 30s timeout). */
    public ContainerVMMProviderFactory() {
        this(new ContainerRuntimeConfig());
    }

    /** Creates a factory with the given runtime configuration. */
    public ContainerVMMProviderFactory(ContainerRuntimeConfig config) {
        this.cliExecutor = new CLIExecutor(config);
    }

    /** Package-private constructor for testing — accepts a pre-built {@link CLIExecutor}. */
    ContainerVMMProviderFactory(CLIExecutor cliExecutor) {
        this.cliExecutor = cliExecutor;
    }

    /**
     * Verifies the container runtime is reachable, then returns a new {@link ContainerVMMProvider}.
     *
     * <p>Executes {@code <cli> info} via a {@link CLIExecutor}. If the command fails,
     * wraps the original exception in a descriptive {@link VMMException}.
     *
     * @throws VMMException if the container runtime is unavailable
     */
    @Override
    public VMMProvider createProvider() {
        try {
            cliExecutor.execute("info");
        } catch (VMMException e) {
            throw new VMMException("Container runtime unavailable: " + e.getMessage(), e, e.isTransient());
        }
        return new ContainerVMMProvider(cliExecutor);
    }

    /** Creates a {@link ContainerVirtualDisk} with the given ID and size. */
    @Override
    public VirtualDisk createDisk(String diskId, long sizeBytes) {
        return new ContainerVirtualDisk(diskId, sizeBytes);
    }

    /** Creates a {@link ContainerVirtualNetworkDevice} with the given ID and MAC address. */
    @Override
    public VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress) {
        return new ContainerVirtualNetworkDevice(deviceId, macAddress);
    }
}

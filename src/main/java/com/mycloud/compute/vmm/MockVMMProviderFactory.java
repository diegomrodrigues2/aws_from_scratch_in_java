package com.mycloud.compute.vmm;

/**
 * Concrete Abstract Factory that creates the Mock family of VMM objects.
 * Used for testing and development; all VM operations are simulated in-memory.
 *
 * Inject a {@link MockVMMConfig} to configure failure scenarios.
 */
public class MockVMMProviderFactory implements VMMProviderFactory {

    private final MockVMMConfig config;

    /** Creates a factory with no configured failures (happy-path mode). */
    public MockVMMProviderFactory() {
        this(new MockVMMConfig());
    }

    /** Creates a factory with the given failure configuration. */
    public MockVMMProviderFactory(MockVMMConfig config) {
        this.config = config;
    }

    @Override
    public VMMProvider createProvider() {
        return new MockVMMProvider(config);
    }

    @Override
    public VirtualDisk createDisk(String diskId, long sizeBytes) {
        return new MockVirtualDisk(diskId, sizeBytes);
    }

    @Override
    public VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress) {
        return new MockVirtualNetworkDevice(deviceId, macAddress);
    }
}

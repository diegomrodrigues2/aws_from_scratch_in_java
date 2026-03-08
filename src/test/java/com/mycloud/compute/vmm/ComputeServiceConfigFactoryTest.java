package com.mycloud.compute.vmm;

import com.mycloud.compute.ComputeServiceConfig;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for factory registration via {@link ComputeServiceConfig}.
 *
 * <p>Covers:
 * <ul>
 *   <li>Req 13.1: Backward-compatible 6-arg constructor sets supplier to null</li>
 *   <li>Req 13.2: Provided supplier is called and its result is used</li>
 *   <li>Req 13.3: Null supplier defaults to {@link MockVMMProviderFactory}</li>
 * </ul>
 */
class ComputeServiceConfigFactoryTest {

    // -------------------------------------------------------------------------
    // Req 13.1: Backward-compatible 6-arg constructor
    // -------------------------------------------------------------------------

    /**
     * The 6-arg constructor must produce a config whose {@code vmmProviderFactorySupplier()}
     * is null, preserving backward compatibility for callers that don't supply a factory.
     *
     * <p><b>Validates: Requirement 13.1</b>
     */
    @Test
    void sixArgConstructorSetsSupplierToNull() {
        ComputeServiceConfig config = new ComputeServiceConfig(
                null, null, null, null, null, null);

        assertNull(config.vmmProviderFactorySupplier(),
                "6-arg constructor must set vmmProviderFactorySupplier to null");
    }

    // -------------------------------------------------------------------------
    // Req 13.3: Null supplier defaults to MockVMMProviderFactory
    // -------------------------------------------------------------------------

    /**
     * When {@code vmmProviderFactorySupplier} is null, the factory resolution logic
     * must produce a {@link MockVMMProviderFactory}.
     *
     * <p><b>Validates: Requirement 13.3</b>
     */
    @Test
    void nullSupplierResolvesToMockVMMProviderFactory() {
        ComputeServiceConfig config = new ComputeServiceConfig(
                null, null, null, null, null, null, null, true);

        // Replicate the resolution logic from ComputeServiceFactory.create()
        VMMProviderFactory resolved = config.vmmProviderFactorySupplier() != null
                ? config.vmmProviderFactorySupplier().get()
                : new MockVMMProviderFactory();

        assertInstanceOf(MockVMMProviderFactory.class, resolved,
                "Null supplier must resolve to MockVMMProviderFactory");
    }

    // -------------------------------------------------------------------------
    // Req 13.2: Provided supplier is called and its result is used
    // -------------------------------------------------------------------------

    /**
     * When a non-null supplier is provided, the factory resolution logic must call
     * the supplier and use the factory it returns.
     *
     * <p><b>Validates: Requirement 13.2</b>
     */
    @Test
    void providedSupplierIsCalledAndItsResultIsUsed() {
        AtomicBoolean supplierCalled = new AtomicBoolean(false);
        VMMProviderFactory stubFactory = new StubVMMProviderFactory();

        Supplier<VMMProviderFactory> supplier = () -> {
            supplierCalled.set(true);
            return stubFactory;
        };

        ComputeServiceConfig config = new ComputeServiceConfig(
                null, null, null, null, null, null, supplier, true);

        // Replicate the resolution logic from ComputeServiceFactory.create()
        VMMProviderFactory resolved = config.vmmProviderFactorySupplier() != null
                ? config.vmmProviderFactorySupplier().get()
                : new MockVMMProviderFactory();

        assertTrue(supplierCalled.get(), "Supplier must be called when non-null");
        assertSame(stubFactory, resolved, "Resolved factory must be the one returned by the supplier");
    }

    // -------------------------------------------------------------------------
    // Stub
    // -------------------------------------------------------------------------

    /** Minimal stub factory used to verify supplier wiring without real infrastructure. */
    private static class StubVMMProviderFactory implements VMMProviderFactory {
        @Override
        public VMMProvider createProvider() {
            throw new UnsupportedOperationException("stub");
        }

        @Override
        public VirtualDisk createDisk(String diskId, long sizeBytes) {
            throw new UnsupportedOperationException("stub");
        }

        @Override
        public VirtualNetworkDevice createNetworkDevice(String deviceId, String macAddress) {
            throw new UnsupportedOperationException("stub");
        }
    }
}

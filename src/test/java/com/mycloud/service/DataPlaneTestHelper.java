package com.mycloud.service;

/**
 * Test helper that exposes package-private DataPlane methods for testing.
 * Only for use in tests.
 */
public final class DataPlaneTestHelper {

    private DataPlaneTestHelper() {}

    /** Resets the DataPlane singleton so tests can re-initialize it. */
    public static void resetInstance() {
        DataPlane.resetInstance();
    }
}

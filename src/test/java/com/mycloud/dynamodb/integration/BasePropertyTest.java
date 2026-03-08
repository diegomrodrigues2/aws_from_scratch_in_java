package com.mycloud.dynamodb.integration;

import net.jqwik.api.lifecycle.BeforeTry;

/**
 * Base class for property-based tests using jqwik.
 * 
 * <p>Extends {@link BaseIntegrationTest} to inherit cluster lifecycle management
 * and adds jqwik-specific configuration for property-based testing.
 * 
 * <p>Property tests verify correctness properties over a large space of generated inputs
 * (minimum 100 iterations per property as specified in the design).
 * 
 * <p>Example usage:
 * <pre>
 * {@code
 * @Property
 * void itemRoundTrip(@ForAll("validItems") Item item) {
 *     client.putItem(tableName, item);
 *     Item retrieved = client.getItem(tableName, item.getKey());
 *     assertEquals(item, retrieved);
 * }
 * }
 * </pre>
 * 
 * <p>Requirements: 1.1, 1.2, 1.3, 1.4, NF-2.1, NF-2.2
 */
public abstract class BasePropertyTest extends BaseIntegrationTest {

    /**
     * Hook executed before each property test try.
     * Can be overridden by subclasses for per-try setup.
     */
    @BeforeTry
    void beforeEachTry() {
        // Default: no-op
        // Subclasses can override for per-try initialization
    }
}

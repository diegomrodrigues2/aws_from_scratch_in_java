package com.mycloud.vpc.control;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link MappingService}.
 *
 * <p>Covers registration, deregistration, resolution, and Observer notifications.
 *
 * <p>Requirements: 7.1–7.7
 */
class MappingServiceTest {

    private MappingService mappingService;

    // -------------------------------------------------------------------------
    // In-memory test observer
    // -------------------------------------------------------------------------

    static class TestObserver implements MappingObserver {
        List<MappingEntry> changedEntries = new ArrayList<>();
        List<String> removedKeys = new ArrayList<>();

        @Override
        public void onMappingChanged(MappingEntry entry) {
            changedEntries.add(entry);
        }

        @Override
        public void onMappingRemoved(int vni, String privateIp) {
            removedKeys.add(vni + ":" + privateIp);
        }
    }

    @BeforeEach
    void setUp() {
        mappingService = new MappingService();
    }

    // -------------------------------------------------------------------------
    // Test 1: register_success
    // -------------------------------------------------------------------------

    @Test
    void register_success() {
        mappingService.register(100, "10.0.1.5", "host-A");

        Optional<MappingEntry> result = mappingService.resolve(100, "10.0.1.5");

        assertTrue(result.isPresent());
        assertEquals(100, result.get().vni());
        assertEquals("10.0.1.5", result.get().privateIp());
        assertEquals("host-A", result.get().hostId());
    }

    // -------------------------------------------------------------------------
    // Test 2: register_updatesExistingMapping
    // -------------------------------------------------------------------------

    @Test
    void register_updatesExistingMapping() {
        mappingService.register(100, "10.0.1.5", "host-A");
        mappingService.register(100, "10.0.1.5", "host-B");

        Optional<MappingEntry> result = mappingService.resolve(100, "10.0.1.5");

        assertTrue(result.isPresent());
        assertEquals("host-B", result.get().hostId());
    }

    // -------------------------------------------------------------------------
    // Test 3: deregister_success
    // -------------------------------------------------------------------------

    @Test
    void deregister_success() {
        mappingService.register(100, "10.0.1.5", "host-A");
        mappingService.deregister(100, "10.0.1.5");

        Optional<MappingEntry> result = mappingService.resolve(100, "10.0.1.5");

        assertTrue(result.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Test 4: deregister_nonExistent_noException
    // -------------------------------------------------------------------------

    @Test
    void deregister_nonExistent_noException() {
        assertDoesNotThrow(() -> mappingService.deregister(999, "192.168.0.1"));
    }

    // -------------------------------------------------------------------------
    // Test 5: resolve_unknownMapping_returnsEmpty
    // -------------------------------------------------------------------------

    @Test
    void resolve_unknownMapping_returnsEmpty() {
        Optional<MappingEntry> result = mappingService.resolve(42, "172.16.0.1");

        assertTrue(result.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Test 6: addObserver_notifiedOnRegister
    // -------------------------------------------------------------------------

    @Test
    void addObserver_notifiedOnRegister() {
        TestObserver observer = new TestObserver();
        mappingService.addObserver(observer);

        mappingService.register(200, "10.0.2.10", "host-X");

        assertEquals(1, observer.changedEntries.size());
        MappingEntry notified = observer.changedEntries.get(0);
        assertEquals(200, notified.vni());
        assertEquals("10.0.2.10", notified.privateIp());
        assertEquals("host-X", notified.hostId());
    }

    // -------------------------------------------------------------------------
    // Test 7: addObserver_notifiedOnDeregister
    // -------------------------------------------------------------------------

    @Test
    void addObserver_notifiedOnDeregister() {
        TestObserver observer = new TestObserver();
        mappingService.addObserver(observer);

        mappingService.register(200, "10.0.2.10", "host-X");
        mappingService.deregister(200, "10.0.2.10");

        assertEquals(1, observer.removedKeys.size());
        assertEquals("200:10.0.2.10", observer.removedKeys.get(0));
    }

    // -------------------------------------------------------------------------
    // Test 8: removeObserver_notNotifiedAfterRemoval
    // -------------------------------------------------------------------------

    @Test
    void removeObserver_notNotifiedAfterRemoval() {
        TestObserver observer = new TestObserver();
        mappingService.addObserver(observer);
        mappingService.removeObserver(observer);

        mappingService.register(300, "10.0.3.1", "host-Z");

        assertTrue(observer.changedEntries.isEmpty());
    }

    // -------------------------------------------------------------------------
    // Test 9: multipleObservers_allNotified
    // -------------------------------------------------------------------------

    @Test
    void multipleObservers_allNotified() {
        TestObserver observer1 = new TestObserver();
        TestObserver observer2 = new TestObserver();
        mappingService.addObserver(observer1);
        mappingService.addObserver(observer2);

        mappingService.register(400, "10.0.4.1", "host-Q");

        assertEquals(1, observer1.changedEntries.size());
        assertEquals(1, observer2.changedEntries.size());
        assertEquals("host-Q", observer1.changedEntries.get(0).hostId());
        assertEquals("host-Q", observer2.changedEntries.get(0).hostId());
    }
}

package com.mycloud.compute.agent;

import com.mycloud.vpc.data.VirtualPacket;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * In-memory implementation of {@link VxlanTransport} for use in tests.
 *
 * <p>Stores all sent packets in a list so tests can inspect what was sent.
 * Each entry captures the destination host ID, VNI, and the {@link VirtualPacket}.
 *
 * <p>Requirements: 6.1, 6.4
 */
public class InMemoryVxlanTransport implements VxlanTransport {

    /**
     * Immutable record capturing a single VXLAN send operation.
     */
    public record SentEntry(String destinationHostId, int vni, VirtualPacket packet) {}

    private final List<SentEntry> sentEntries = new ArrayList<>();

    @Override
    public void send(String destinationHostId, int vni, VirtualPacket packet) {
        sentEntries.add(new SentEntry(destinationHostId, vni, packet));
    }

    /** Returns an unmodifiable view of all entries sent via this transport. */
    public List<SentEntry> getSentEntries() {
        return Collections.unmodifiableList(sentEntries);
    }

    /** Clears all recorded entries. Useful for resetting state between test cases. */
    public void clear() {
        sentEntries.clear();
    }
}

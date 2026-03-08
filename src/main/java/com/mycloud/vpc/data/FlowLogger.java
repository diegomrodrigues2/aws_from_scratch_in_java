package com.mycloud.vpc.data;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Emits flow log records for auditing and diagnostics.
 *
 * <p>Supports per-VirtualNetwork, per-Subnet, and per-Attachment logging configuration.
 * Any combination of scopes may be enabled simultaneously; a flow is logged when its
 * attachment, subnet, or virtual network is in the enabled set.
 *
 * <p>Requirements: 11.1, 11.2, 11.3
 */
public class FlowLogger {

    private final Set<String> enabledVirtualNetworks = ConcurrentHashMap.newKeySet();
    private final Set<String> enabledSubnets = ConcurrentHashMap.newKeySet();
    private final Set<String> enabledAttachments = ConcurrentHashMap.newKeySet();
    private final List<FlowLogRecord> records = Collections.synchronizedList(new ArrayList<>());

    // --- Enable / disable per scope ---

    public void enableForVirtualNetwork(String vnId) { enabledVirtualNetworks.add(vnId); }
    public void enableForSubnet(String subnetId) { enabledSubnets.add(subnetId); }
    public void enableForAttachment(String attachmentId) { enabledAttachments.add(attachmentId); }

    public void disableForVirtualNetwork(String vnId) { enabledVirtualNetworks.remove(vnId); }
    public void disableForSubnet(String subnetId) { enabledSubnets.remove(subnetId); }
    public void disableForAttachment(String attachmentId) { enabledAttachments.remove(attachmentId); }

    // --- Scope queries ---

    /** Returns true if flow logging is enabled for the given attachment. */
    public boolean isEnabledForAttachment(String attachmentId) {
        return enabledAttachments.contains(attachmentId);
    }

    /** Returns true if flow logging is enabled for the given subnet. */
    public boolean isEnabledForSubnet(String subnetId) {
        return enabledSubnets.contains(subnetId);
    }

    /** Returns true if flow logging is enabled for the given virtual network. */
    public boolean isEnabledForVirtualNetwork(String vnId) {
        return enabledVirtualNetworks.contains(vnId);
    }

    // --- Record emission ---

    /**
     * Appends a {@link FlowLogRecord} to the log store.
     * Callers are responsible for checking the relevant scope before invoking this method.
     */
    public void log(FlowLogRecord record) {
        records.add(record);
    }

    // --- Inspection (primarily for testing) ---

    /** Returns an unmodifiable view of all logged records. */
    public List<FlowLogRecord> getRecords() {
        return Collections.unmodifiableList(records);
    }

    /** Clears all logged records. */
    public void clear() {
        records.clear();
    }
}

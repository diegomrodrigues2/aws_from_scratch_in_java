package com.mycloud.vpc.control;

/**
 * Topology change event emitted by VpcService for compute and other consumers.
 * Carries the event type, the affected resource identifier, and the event timestamp.
 *
 * <p>Requirements: 7.1, 7.6
 */
public record TopologyEvent(EventType type, String resourceId, long timestamp) {

    /** Classifies the kind of topology change that occurred. */
    public enum EventType {
        /** A new Attachment was created and registered in the overlay. */
        ATTACHMENT_CREATED,
        /** An existing Attachment was removed from the overlay. */
        ATTACHMENT_REMOVED,
        /** A Subnet's configuration (e.g. RouteDomain or NetworkAcl association) changed. */
        SUBNET_CHANGED
    }
}

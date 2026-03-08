package com.mycloud.vpc.data;

/**
 * Represents the final forwarding decision for a flow in the Data Plane.
 *
 * <ul>
 *   <li>{@link #ACCEPT} — the flow was permitted and forwarded</li>
 *   <li>{@link #REJECT} — the flow was denied at some stage of the PacketPipeline</li>
 * </ul>
 *
 * Recorded in {@link FlowContext} and emitted in {@link FlowLogRecord}.
 */
public enum FlowAction {

    /** Flow was permitted and forwarded through the pipeline. */
    ACCEPT,

    /** Flow was denied; packet was dropped and the rejection reason recorded. */
    REJECT
}

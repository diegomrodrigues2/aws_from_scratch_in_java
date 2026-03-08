package com.mycloud.distributed.clock;

/**
 * Represents the causal relationship between two events in a distributed system.
 * Used by VectorClock.compareTo() to express ordering.
 */
public enum CausalOrder {
    /** Event a happened strictly before event b (a < b). */
    HAPPENED_BEFORE,

    /** Event a happened strictly after event b (a > b). */
    HAPPENED_AFTER,

    /** Events are concurrent — neither happened before the other (a || b). */
    CONCURRENT
}

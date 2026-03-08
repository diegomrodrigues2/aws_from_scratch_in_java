package com.mycloud.storage.async.lifecycle;

import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;

/**
 * Strategy abstraction used by the lifecycle evaluator to compose eligibility checks.
 */
public interface LifecycleStrategy {
    boolean isEligible(ObjectHead head, ObjectVersion version, LifecycleRule rule);
}

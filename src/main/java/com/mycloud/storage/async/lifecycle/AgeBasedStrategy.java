package com.mycloud.storage.async.lifecycle;

import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;

/**
 * Evaluates time-based lifecycle constraints such as transitions and expirations.
 */
public final class AgeBasedStrategy implements LifecycleStrategy {

    private static final long MILLIS_PER_DAY = 24L * 60L * 60L * 1_000L;

    @Override
    public boolean isEligible(ObjectHead head, ObjectVersion version, LifecycleRule rule) {
        long ageDays = Math.max(0L, (System.currentTimeMillis() - version.createdHlc()) / MILLIS_PER_DAY);
        boolean transitionEligible = rule.transitions().stream().anyMatch(transition -> ageDays >= transition.days());
        boolean expirationEligible = rule.expirationDays() > 0 && ageDays >= rule.expirationDays();
        boolean nonCurrentEligible = rule.noncurrentVersionExpirationDays() > 0
                && ageDays >= rule.noncurrentVersionExpirationDays();
        return transitionEligible || expirationEligible || nonCurrentEligible;
    }
}

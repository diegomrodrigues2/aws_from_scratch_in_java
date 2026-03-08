package com.mycloud.storage.async.lifecycle;

import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;

/**
 * Supports optional size bounds encoded as reserved lifecycle filter tags.
 */
public final class SizeBasedStrategy implements LifecycleStrategy {

    private static final String MIN_SIZE_BYTES = "minSizeBytes";
    private static final String MAX_SIZE_BYTES = "maxSizeBytes";

    @Override
    public boolean isEligible(ObjectHead head, ObjectVersion version, LifecycleRule rule) {
        Long minSize = parse(rule.filterTags().get(MIN_SIZE_BYTES));
        Long maxSize = parse(rule.filterTags().get(MAX_SIZE_BYTES));
        long sizeBytes = version.sizeBytes();
        if (minSize != null && sizeBytes < minSize) {
            return false;
        }
        if (maxSize != null && sizeBytes > maxSize) {
            return false;
        }
        return true;
    }

    private Long parse(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}

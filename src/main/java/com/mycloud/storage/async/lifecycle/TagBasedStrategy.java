package com.mycloud.storage.async.lifecycle;

import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;

import java.util.Map;

/**
 * Matches lifecycle rules against user-defined object tags.
 */
public final class TagBasedStrategy implements LifecycleStrategy {

    @Override
    public boolean isEligible(ObjectHead head, ObjectVersion version, LifecycleRule rule) {
        Map<String, String> requiredTags = rule.filterTags().entrySet().stream()
                .filter(entry -> !"minSizeBytes".equals(entry.getKey()) && !"maxSizeBytes".equals(entry.getKey()))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue));
        if (requiredTags.isEmpty()) {
            return true;
        }
        return requiredTags.entrySet().stream()
                .allMatch(entry -> entry.getValue().equals(version.tagsBlob().get(entry.getKey())));
    }
}

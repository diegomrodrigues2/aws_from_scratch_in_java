package com.mycloud.storage.serialization;

import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.model.enums.OperationType;
import com.mycloud.storage.model.enums.StorageClass;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ChangeLogEntrySerializer {
    String serialize(ChangeLogEntry value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("entryId", value.entryId());
        map.put("bucketId", value.bucketId());
        map.put("objectKey", value.objectKey());
        map.put("versionId", value.versionId());
        map.put("operationType", value.operationType().name());
        map.put("manifestRef", value.manifestRef());
        map.put("sourceRegion", value.sourceRegion());
        map.put("timestampHlc", value.timestampHlc());
        map.put("shardId", value.shardId());
        map.put("sequenceNumber", value.sequenceNumber());
        return JsonUtil.toJson(map);
    }
}

final class ChangeLogEntryParser {
    ChangeLogEntry parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new ChangeLogEntry(
                JsonUtil.getString(map, "entryId"),
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getString(map, "objectKey"),
                JsonUtil.getString(map, "versionId"),
                AsyncCodecs.enumVal(map, "operationType", OperationType.class),
                JsonUtil.getString(map, "manifestRef"),
                JsonUtil.getString(map, "sourceRegion"),
                JsonUtil.getLong(map, "timestampHlc"),
                JsonUtil.getString(map, "shardId"),
                JsonUtil.getLong(map, "sequenceNumber")
        );
    }
}

final class LifecycleRuleSerializer {
    String serialize(LifecycleRule value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ruleId", value.ruleId());
        map.put("bucketId", value.bucketId());
        map.put("enabled", value.enabled());
        map.put("filterPrefix", value.filterPrefix());
        map.put("filterTags", value.filterTags());
        List<Object> transitions = new ArrayList<>();
        for (LifecycleRule.Transition transition : value.transitions()) {
            Map<String, Object> encoded = new LinkedHashMap<>();
            encoded.put("days", transition.days());
            encoded.put("targetStorageClass", transition.targetStorageClass().name());
            transitions.add(encoded);
        }
        map.put("transitions", transitions);
        map.put("expirationDays", value.expirationDays());
        map.put("noncurrentVersionExpirationDays", value.noncurrentVersionExpirationDays());
        return JsonUtil.toJson(map);
    }
}

final class LifecycleRuleParser {
    LifecycleRule parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        List<LifecycleRule.Transition> transitions = new ArrayList<>();
        for (Object item : JsonUtil.getList(map, "transitions")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) item;
            transitions.add(new LifecycleRule.Transition(
                    JsonUtil.getInt(raw, "days"),
                    AsyncCodecs.enumVal(raw, "targetStorageClass", StorageClass.class)
            ));
        }
        return new LifecycleRule(
                JsonUtil.getString(map, "ruleId"),
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getBoolean(map, "enabled"),
                JsonUtil.getString(map, "filterPrefix"),
                AsyncCodecs.stringMap(map, "filterTags"),
                transitions,
                JsonUtil.getInt(map, "expirationDays"),
                JsonUtil.getInt(map, "noncurrentVersionExpirationDays")
        );
    }
}

final class ReplicationRuleSerializer {
    String serialize(ReplicationRule value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("ruleId", value.ruleId());
        map.put("sourceBucketId", value.sourceBucketId());
        map.put("destinationBucketId", value.destinationBucketId());
        map.put("destinationRegion", value.destinationRegion());
        map.put("enabled", value.enabled());
        map.put("filterPrefix", value.filterPrefix());
        map.put("replicateDeleteMarkers", value.replicateDeleteMarkers());
        map.put("maxRetries", value.maxRetries());
        return JsonUtil.toJson(map);
    }
}

final class ReplicationRuleParser {
    ReplicationRule parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new ReplicationRule(
                JsonUtil.getString(map, "ruleId"),
                JsonUtil.getString(map, "sourceBucketId"),
                JsonUtil.getString(map, "destinationBucketId"),
                JsonUtil.getString(map, "destinationRegion"),
                JsonUtil.getBoolean(map, "enabled"),
                JsonUtil.getString(map, "filterPrefix"),
                JsonUtil.getBoolean(map, "replicateDeleteMarkers"),
                JsonUtil.getInt(map, "maxRetries")
        );
    }
}

final class AsyncCodecs {
    private AsyncCodecs() {}

    static <T extends Enum<T>> T enumVal(Map<String, Object> map, String key, Class<T> type) {
        String value = JsonUtil.getString(map, key);
        return value == null ? null : Enum.valueOf(type, value);
    }

    static Map<String, String> stringMap(Map<String, Object> source, String key) {
        Map<String, Object> raw = JsonUtil.getMap(source, key);
        if (raw == null) {
            return Map.of();
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, Object> entry : raw.entrySet()) {
            result.put(entry.getKey(), entry.getValue() == null ? null : String.valueOf(entry.getValue()));
        }
        return result;
    }
}

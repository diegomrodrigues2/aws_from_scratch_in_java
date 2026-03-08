package com.mycloud.storage.serialization;

import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.VersioningConfig;
import com.mycloud.storage.model.enums.BucketStatus;
import com.mycloud.storage.model.enums.VersioningState;

import java.util.LinkedHashMap;
import java.util.Map;

final class BucketDirectoryEntrySerializer {
    String serialize(BucketDirectoryEntry value) {
        return JsonUtil.toJson(encode(value));
    }

    static Map<String, Object> encode(BucketDirectoryEntry value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("bucketName", value.bucketName());
        map.put("bucketId", value.bucketId());
        map.put("ownerTenantId", value.ownerTenantId());
        map.put("homeRegion", value.homeRegion());
        map.put("versioningState", value.versioningState().name());
        map.put("lifecycleCfgRef", value.lifecycleCfgRef());
        map.put("replicationCfgRef", value.replicationCfgRef());
        map.put("status", value.status().name());
        map.put("createdAt", value.createdAt());
        return map;
    }
}

final class BucketDirectoryEntryParser {
    BucketDirectoryEntry parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new BucketDirectoryEntry(
                JsonUtil.getString(map, "bucketName"),
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getString(map, "ownerTenantId"),
                JsonUtil.getString(map, "homeRegion"),
                ControlPlaneCodecs.enumVal(map, "versioningState", VersioningState.class),
                JsonUtil.getString(map, "lifecycleCfgRef"),
                JsonUtil.getString(map, "replicationCfgRef"),
                ControlPlaneCodecs.enumVal(map, "status", BucketStatus.class),
                JsonUtil.getLong(map, "createdAt")
        );
    }
}

final class VersioningConfigSerializer {
    String serialize(VersioningConfig value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("bucketId", value.bucketId());
        map.put("state", value.state().name());
        map.put("updatedAt", value.updatedAt());
        return JsonUtil.toJson(map);
    }
}

final class VersioningConfigParser {
    VersioningConfig parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new VersioningConfig(
                JsonUtil.getString(map, "bucketId"),
                ControlPlaneCodecs.enumVal(map, "state", VersioningState.class),
                JsonUtil.getLong(map, "updatedAt")
        );
    }
}

final class ControlPlaneCodecs {
    private ControlPlaneCodecs() {}

    static <T extends Enum<T>> T enumVal(Map<String, Object> map, String key, Class<T> type) {
        String value = JsonUtil.getString(map, key);
        return value == null ? null : Enum.valueOf(type, value);
    }
}

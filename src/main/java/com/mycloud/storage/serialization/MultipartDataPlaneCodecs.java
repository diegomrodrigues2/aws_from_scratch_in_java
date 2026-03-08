package com.mycloud.storage.serialization;

import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.StorageNodeStatus;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.MultipartUploadState;
import com.mycloud.storage.model.enums.NodeHealth;

import java.util.LinkedHashMap;
import java.util.Map;

final class MultipartUploadSerializer {
    String serialize(MultipartUpload value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("uploadId", value.uploadId());
        map.put("bucketId", value.bucketId());
        map.put("objectKey", value.objectKey());
        map.put("tentativeVersionId", value.tentativeVersionId());
        map.put("checksumAlg", enumName(value.checksumAlg()));
        map.put("metadataBlob", value.metadataBlob());
        map.put("initiatedAt", value.initiatedAt());
        map.put("state", value.state().name());
        return JsonUtil.toJson(map);
    }

    private String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }
}

final class MultipartUploadParser {
    MultipartUpload parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new MultipartUpload(
                JsonUtil.getString(map, "uploadId"),
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getString(map, "objectKey"),
                JsonUtil.getString(map, "tentativeVersionId"),
                MultipartDataPlaneCodecs.enumVal(map, "checksumAlg", ChecksumAlgorithm.class),
                MultipartDataPlaneCodecs.stringMap(map, "metadataBlob"),
                JsonUtil.getLong(map, "initiatedAt"),
                MultipartDataPlaneCodecs.enumVal(map, "state", MultipartUploadState.class)
        );
    }
}

final class MultipartPartSerializer {
    String serialize(MultipartPart value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("uploadId", value.uploadId());
        map.put("partNumber", value.partNumber());
        map.put("tempManifestId", value.tempManifestId());
        map.put("etag", value.etag());
        map.put("checksum", value.checksum());
        map.put("sizeBytes", value.sizeBytes());
        return JsonUtil.toJson(map);
    }
}

final class MultipartPartParser {
    MultipartPart parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new MultipartPart(
                JsonUtil.getString(map, "uploadId"),
                JsonUtil.getInt(map, "partNumber"),
                JsonUtil.getString(map, "tempManifestId"),
                JsonUtil.getString(map, "etag"),
                JsonUtil.getString(map, "checksum"),
                JsonUtil.getLong(map, "sizeBytes")
        );
    }
}

final class StorageNodeStatusSerializer {
    String serialize(StorageNodeStatus value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("nodeId", value.nodeId());
        map.put("availabilityZone", value.availabilityZone());
        map.put("health", value.health().name());
        map.put("diskUsageBytes", value.diskUsageBytes());
        map.put("totalDiskBytes", value.totalDiskBytes());
        map.put("chunksStored", value.chunksStored());
        map.put("lastHealthCheckAt", value.lastHealthCheckAt());
        map.put("uptimeMs", value.uptimeMs());
        return JsonUtil.toJson(map);
    }
}

final class StorageNodeStatusParser {
    StorageNodeStatus parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        return new StorageNodeStatus(
                JsonUtil.getString(map, "nodeId"),
                JsonUtil.getString(map, "availabilityZone"),
                MultipartDataPlaneCodecs.enumVal(map, "health", NodeHealth.class),
                JsonUtil.getLong(map, "diskUsageBytes"),
                JsonUtil.getLong(map, "totalDiskBytes"),
                JsonUtil.getLong(map, "chunksStored"),
                JsonUtil.getLong(map, "lastHealthCheckAt"),
                JsonUtil.getLong(map, "uptimeMs")
        );
    }
}

final class MultipartDataPlaneCodecSupport {
    private MultipartDataPlaneCodecSupport() {}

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

final class MultipartDataPlaneCodecs {
    private MultipartDataPlaneCodecs() {}

    static <T extends Enum<T>> T enumVal(Map<String, Object> map, String key, Class<T> type) {
        return MultipartDataPlaneCodecSupport.enumVal(map, key, type);
    }

    static Map<String, String> stringMap(Map<String, Object> source, String key) {
        return MultipartDataPlaneCodecSupport.stringMap(source, key);
    }
}

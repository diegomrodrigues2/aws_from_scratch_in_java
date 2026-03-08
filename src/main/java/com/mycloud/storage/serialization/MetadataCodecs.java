package com.mycloud.storage.serialization;

import com.mycloud.storage.metadata.PartitionMap;
import com.mycloud.storage.model.ListObjectsV2Response;
import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.ReplicationGroup;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.ReplicaRole;
import com.mycloud.storage.model.enums.ReplicaStatus;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.SplitState;
import com.mycloud.storage.model.enums.StorageClass;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ObjectHeadSerializer {
    String serialize(ObjectHead value) {
        return JsonUtil.toJson(MetadataCodecSupport.encodeObjectHead(value));
    }
}

final class ObjectHeadParser {
    ObjectHead parse(String json) {
        return MetadataCodecSupport.decodeObjectHead(JsonUtil.parseObject(json));
    }
}

final class ObjectVersionSerializer {
    String serialize(ObjectVersion value) {
        return JsonUtil.toJson(MetadataCodecSupport.encodeObjectVersion(value));
    }
}

final class ObjectVersionParser {
    ObjectVersion parse(String json) {
        return MetadataCodecSupport.decodeObjectVersion(JsonUtil.parseObject(json));
    }
}

final class ListObjectsV2ResponseSerializer {
    String serialize(ListObjectsV2Response value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("bucketName", value.bucketName());
        map.put("prefix", value.prefix());
        map.put("delimiter", value.delimiter());
        map.put("maxKeys", value.maxKeys());
        map.put("truncated", value.truncated());
        map.put("continuationToken", value.continuationToken());
        map.put("nextContinuationToken", value.nextContinuationToken());
        List<Object> contents = new ArrayList<>();
        for (ObjectHead head : value.contents()) {
            contents.add(MetadataCodecSupport.encodeObjectHead(head));
        }
        map.put("contents", contents);
        map.put("commonPrefixes", value.commonPrefixes());
        map.put("keyCount", value.keyCount());
        return JsonUtil.toJson(map);
    }
}

final class ListObjectsV2ResponseParser {
    ListObjectsV2Response parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        List<ObjectHead> contents = new ArrayList<>();
        for (Object item : JsonUtil.getList(map, "contents")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) item;
            contents.add(MetadataCodecSupport.decodeObjectHead(raw));
        }
        List<String> prefixes = new ArrayList<>();
        for (Object item : JsonUtil.getList(map, "commonPrefixes")) {
            prefixes.add(String.valueOf(item));
        }
        return new ListObjectsV2Response(
                JsonUtil.getString(map, "bucketName"),
                JsonUtil.getString(map, "prefix"),
                JsonUtil.getString(map, "delimiter"),
                JsonUtil.getInt(map, "maxKeys"),
                JsonUtil.getBoolean(map, "truncated"),
                JsonUtil.getString(map, "continuationToken"),
                JsonUtil.getString(map, "nextContinuationToken"),
                contents,
                prefixes,
                JsonUtil.getInt(map, "keyCount")
        );
    }
}

final class PartitionMapSerializer {
    String serialize(PartitionMap value) {
        Map<String, Object> map = new LinkedHashMap<>();
        List<Object> partitions = new ArrayList<>();
        for (MetadataPartition partition : value.partitions()) {
            partitions.add(MetadataCodecSupport.encodeMetadataPartition(partition));
        }
        map.put("partitions", partitions);
        return JsonUtil.toJson(map);
    }
}

final class PartitionMapParser {
    PartitionMap parse(String json) {
        Map<String, Object> map = JsonUtil.parseObject(json);
        List<MetadataPartition> partitions = new ArrayList<>();
        for (Object item : JsonUtil.getList(map, "partitions")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) item;
            partitions.add(MetadataCodecSupport.decodeMetadataPartition(raw));
        }
        return new PartitionMap(partitions);
    }
}

final class MetadataCodecSupport {

    private MetadataCodecSupport() {}

    static Map<String, Object> encodeObjectHead(ObjectHead value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("bucketId", value.bucketId());
        map.put("objectKey", value.objectKey());
        map.put("currentVersionId", value.currentVersionId());
        map.put("deletedCurrent", value.deletedCurrent());
        map.put("etag", value.etag());
        map.put("checksumAlg", enumName(value.checksumAlg()));
        map.put("checksumValue", value.checksumValue());
        map.put("sizeBytes", value.sizeBytes());
        map.put("storageClass", value.storageClass().name());
        map.put("lastModifiedHlc", value.lastModifiedHlc());
        return map;
    }

    static ObjectHead decodeObjectHead(Map<String, Object> map) {
        return new ObjectHead(
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getString(map, "objectKey"),
                JsonUtil.getString(map, "currentVersionId"),
                JsonUtil.getBoolean(map, "deletedCurrent"),
                JsonUtil.getString(map, "etag"),
                enumVal(map, "checksumAlg", ChecksumAlgorithm.class),
                JsonUtil.getString(map, "checksumValue"),
                JsonUtil.getLong(map, "sizeBytes"),
                enumVal(map, "storageClass", StorageClass.class),
                JsonUtil.getLong(map, "lastModifiedHlc")
        );
    }

    static Map<String, Object> encodeObjectVersion(ObjectVersion value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("bucketId", value.bucketId());
        map.put("objectKey", value.objectKey());
        map.put("versionId", value.versionId());
        map.put("state", value.state().name());
        map.put("manifestId", value.manifestId());
        map.put("deleteMarker", value.deleteMarker());
        map.put("metadataBlob", value.metadataBlob());
        map.put("tagsBlob", value.tagsBlob());
        map.put("aclBlobOrRef", value.aclBlobOrRef());
        map.put("createdHlc", value.createdHlc());
        map.put("sourceRegion", value.sourceRegion());
        map.put("replicationStatus", value.replicationStatus().name());
        map.put("etag", value.etag());
        map.put("checksumAlgorithm", enumName(value.checksumAlgorithm()));
        map.put("checksumValue", value.checksumValue());
        map.put("sizeBytes", value.sizeBytes());
        map.put("storageClass", value.storageClass().name());
        map.put("sourceVersionId", value.sourceVersionId());
        return map;
    }

    static ObjectVersion decodeObjectVersion(Map<String, Object> map) {
        return new ObjectVersion(
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getString(map, "objectKey"),
                JsonUtil.getString(map, "versionId"),
                enumVal(map, "state", ObjectVersionState.class),
                JsonUtil.getString(map, "manifestId"),
                JsonUtil.getBoolean(map, "deleteMarker"),
                stringMap(map, "metadataBlob"),
                stringMap(map, "tagsBlob"),
                JsonUtil.getString(map, "aclBlobOrRef"),
                JsonUtil.getLong(map, "createdHlc"),
                JsonUtil.getString(map, "sourceRegion"),
                enumVal(map, "replicationStatus", ReplicationStatus.class),
                JsonUtil.getString(map, "etag"),
                enumVal(map, "checksumAlgorithm", ChecksumAlgorithm.class),
                JsonUtil.getString(map, "checksumValue"),
                JsonUtil.getLong(map, "sizeBytes"),
                enumVal(map, "storageClass", StorageClass.class),
                JsonUtil.getString(map, "sourceVersionId")
        );
    }

    static Map<String, Object> encodeMetadataPartition(MetadataPartition value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("bucketId", value.bucketId());
        map.put("rangeStart", value.rangeStart());
        map.put("rangeEnd", value.rangeEnd());
        map.put("shardId", value.shardId());
        map.put("epoch", value.epoch());
        map.put("splitState", value.splitState().name());
        map.put("replicationGroup", encodeReplicationGroup(value.replicationGroup()));
        return map;
    }

    static MetadataPartition decodeMetadataPartition(Map<String, Object> map) {
        return new MetadataPartition(
                JsonUtil.getString(map, "bucketId"),
                JsonUtil.getString(map, "rangeStart"),
                JsonUtil.getString(map, "rangeEnd"),
                JsonUtil.getString(map, "shardId"),
                JsonUtil.getLong(map, "epoch"),
                enumVal(map, "splitState", SplitState.class),
                decodeReplicationGroup(JsonUtil.getMap(map, "replicationGroup"))
        );
    }

    private static Map<String, Object> encodeReplicationGroup(ReplicationGroup value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("groupId", value.groupId());
        map.put("shardId", value.shardId());
        List<Object> replicas = new ArrayList<>();
        for (Replica replica : value.replicas()) {
            replicas.add(encodeReplica(replica));
        }
        map.put("replicas", replicas);
        map.put("leaderId", value.leaderId());
        map.put("mapVersion", value.mapVersion());
        return map;
    }

    private static ReplicationGroup decodeReplicationGroup(Map<String, Object> map) {
        List<Replica> replicas = new ArrayList<>();
        for (Object item : JsonUtil.getList(map, "replicas")) {
            @SuppressWarnings("unchecked")
            Map<String, Object> raw = (Map<String, Object>) item;
            replicas.add(decodeReplica(raw));
        }
        return new ReplicationGroup(
                JsonUtil.getString(map, "groupId"),
                JsonUtil.getString(map, "shardId"),
                replicas,
                JsonUtil.getString(map, "leaderId"),
                JsonUtil.getLong(map, "mapVersion")
        );
    }

    private static Map<String, Object> encodeReplica(Replica value) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("replicaId", value.replicaId());
        map.put("storageNodeId", value.storageNodeId());
        map.put("availabilityZone", value.availabilityZone());
        map.put("role", value.role().name());
        map.put("status", value.status().name());
        map.put("lastCommittedLSN", value.lastCommittedLSN());
        return map;
    }

    private static Replica decodeReplica(Map<String, Object> map) {
        return new Replica(
                JsonUtil.getString(map, "replicaId"),
                JsonUtil.getString(map, "storageNodeId"),
                JsonUtil.getString(map, "availabilityZone"),
                enumVal(map, "role", ReplicaRole.class),
                enumVal(map, "status", ReplicaStatus.class),
                JsonUtil.getLong(map, "lastCommittedLSN")
        );
    }

    private static Map<String, String> stringMap(Map<String, Object> source, String key) {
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

    private static String enumName(Enum<?> value) {
        return value == null ? null : value.name();
    }

    private static <T extends Enum<T>> T enumVal(Map<String, Object> map, String key, Class<T> type) {
        String value = JsonUtil.getString(map, key);
        return value == null ? null : Enum.valueOf(type, value);
    }
}

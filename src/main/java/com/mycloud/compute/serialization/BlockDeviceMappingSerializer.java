package com.mycloud.compute.serialization;

import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes a {@link BlockDeviceMapping} to a JSON string.
 */
public final class BlockDeviceMappingSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(BlockDeviceMapping bdm) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("deviceName", bdm.deviceName());
        map.put("volumeId", bdm.volumeId());
        map.put("snapshotId", bdm.snapshotId());
        map.put("sizeGB", bdm.sizeGB());
        map.put("volumeType", bdm.volumeType());
        map.put("deleteOnTermination", bdm.deleteOnTermination());
        return jsonSerializer.serialize(map);
    }

    /** Builds a map representation suitable for embedding in a parent map. */
    Map<String, Object> toMap(BlockDeviceMapping bdm) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("deviceName", bdm.deviceName());
        map.put("volumeId", bdm.volumeId());
        map.put("snapshotId", bdm.snapshotId());
        map.put("sizeGB", bdm.sizeGB());
        map.put("volumeType", bdm.volumeType());
        map.put("deleteOnTermination", bdm.deleteOnTermination());
        return map;
    }
}

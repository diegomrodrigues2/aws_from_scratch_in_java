package com.mycloud.compute.serialization;

import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link BlockDeviceMapping}.
 */
public final class BlockDeviceMappingParser {

    private final JsonParser jsonParser = new JsonParser();

    public BlockDeviceMapping parse(String json) {
        return fromMap(jsonParser.parseObject(json));
    }

    /** Builds a {@link BlockDeviceMapping} from an already-parsed map. */
    BlockDeviceMapping fromMap(Map<String, Object> m) {
        return new BlockDeviceMapping(
                JsonUtil.str(m, "deviceName"),
                JsonUtil.str(m, "volumeId"),
                JsonUtil.str(m, "snapshotId"),
                JsonUtil.lng(m, "sizeGB"),
                JsonUtil.str(m, "volumeType"),
                JsonUtil.bool(m, "deleteOnTermination")
        );
    }
}

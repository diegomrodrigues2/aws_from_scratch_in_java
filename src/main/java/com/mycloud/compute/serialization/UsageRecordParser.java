package com.mycloud.compute.serialization;

import com.mycloud.compute.metering.UsageRecord;
import com.mycloud.compute.metering.UsageType;
import com.mycloud.web.json.JsonParser;

import java.util.Map;

/**
 * Parses a JSON string into a {@link UsageRecord}.
 */
public final class UsageRecordParser {

    private final JsonParser jsonParser = new JsonParser();

    public UsageRecord parse(String json) {
        Map<String, Object> m = jsonParser.parseObject(json);
        return new UsageRecord(
                JsonUtil.str(m, "recordId"),
                JsonUtil.str(m, "instanceId"),
                JsonUtil.enumVal(m, "resourceType", UsageType.class),
                JsonUtil.str(m, "accountId"),
                JsonUtil.lng(m, "startTimestamp"),
                JsonUtil.lng(m, "endTimestamp"),
                JsonUtil.lng(m, "quantity"),
                JsonUtil.str(m, "unit"),
                JsonUtil.strMap(m, "metadata")
        );
    }
}

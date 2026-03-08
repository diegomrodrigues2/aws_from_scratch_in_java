package com.mycloud.vpc.serialization;

import com.mycloud.vpc.intent.Attachment;
import com.mycloud.web.json.JsonSerializer;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Serializes an {@link Attachment} to a JSON string.
 *
 * <p>Requirements: 3.10, 3.11
 */
public final class AttachmentSerializer {

    private final JsonSerializer jsonSerializer = new JsonSerializer();

    public String serialize(Attachment attachment) {
        Map<String, Object> map = new LinkedHashMap<>();
        map.put("attachmentId", attachment.attachmentId());
        map.put("subnetId", attachment.subnetId());
        map.put("virtualNetworkId", attachment.virtualNetworkId());
        map.put("availabilityZone", attachment.availabilityZone());
        map.put("privateIpAddress", attachment.privateIpAddress());
        map.put("macAddress", attachment.macAddress());
        map.put("securityGroupIds", attachment.securityGroupIds());
        map.put("isPrimary", attachment.isPrimary());
        map.put("workloadId", attachment.workloadId());
        map.put("createdAt", attachment.createdAt());
        return jsonSerializer.serialize(map);
    }
}

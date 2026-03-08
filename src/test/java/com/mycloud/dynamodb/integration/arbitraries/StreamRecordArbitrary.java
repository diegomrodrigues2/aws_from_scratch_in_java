package com.mycloud.dynamodb.integration.arbitraries;

import com.mycloud.dynamodb.model.AttributeValue;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.EventType;
import com.mycloud.dynamodb.model.StreamRecord;
import com.mycloud.dynamodb.model.StreamViewType;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Combinators;

import java.util.HashMap;
import java.util.Map;

/**
 * Generates valid {@link StreamRecord} objects for all four {@link StreamViewType}s.
 *
 * <p>Image presence rules per view type:
 * <ul>
 *   <li>KEYS_ONLY — no old/new image</li>
 *   <li>NEW_IMAGE — new image only</li>
 *   <li>OLD_IMAGE — old image only</li>
 *   <li>NEW_AND_OLD_IMAGES — both images present</li>
 * </ul>
 * INSERT events never carry an old image; REMOVE events never carry a new image.
 *
 * <p>Validates: Requirements 20.8
 */
public class StreamRecordArbitrary {

    public static Arbitrary<StreamRecord> arbitrary() {
        return Arbitraries.of(StreamViewType.values())
                .flatMap(StreamRecordArbitrary::forViewType);
    }

    public static Arbitrary<StreamRecord> forViewType(StreamViewType viewType) {
        Arbitrary<String> seqNums = Arbitraries.strings()
                .withChars("0123456789").ofMinLength(10).ofMaxLength(40);
        Arbitrary<EventType> eventTypes = Arbitraries.of(EventType.values());
        Arbitrary<Long> timestamps = Arbitraries.longs().greaterOrEqual(0L);

        return Combinators.combine(seqNums, eventTypes, timestamps)
                .as((seq, event, ts) -> buildRecord(seq, event, viewType, ts));
    }

    private static StreamRecord buildRecord(String seq, EventType event,
                                             StreamViewType viewType, long ts) {
        Map<String, AttributeValue> keys = keyMap();
        Map<String, AttributeValue> oldImage = buildOldImage(event, viewType);
        Map<String, AttributeValue> newImage = buildNewImage(event, viewType);
        return new StreamRecord(seq, event, keys, oldImage, newImage, ts);
    }

    private static Map<String, AttributeValue> keyMap() {
        Map<String, AttributeValue> keys = new HashMap<>();
        keys.put("pk", new AttributeValue(AttributeType.STRING, "pk-value"));
        return keys;
    }

    private static Map<String, AttributeValue> buildOldImage(EventType event, StreamViewType viewType) {
        // INSERT never has an old image; KEYS_ONLY and NEW_IMAGE don't include old image
        if (event == EventType.INSERT) return null;
        if (viewType == StreamViewType.KEYS_ONLY || viewType == StreamViewType.NEW_IMAGE) return null;
        Map<String, AttributeValue> image = new HashMap<>();
        image.put("pk", new AttributeValue(AttributeType.STRING, "pk-value"));
        image.put("data", new AttributeValue(AttributeType.STRING, "old-data"));
        return image;
    }

    private static Map<String, AttributeValue> buildNewImage(EventType event, StreamViewType viewType) {
        // REMOVE never has a new image; KEYS_ONLY and OLD_IMAGE don't include new image
        if (event == EventType.REMOVE) return null;
        if (viewType == StreamViewType.KEYS_ONLY || viewType == StreamViewType.OLD_IMAGE) return null;
        Map<String, AttributeValue> image = new HashMap<>();
        image.put("pk", new AttributeValue(AttributeType.STRING, "pk-value"));
        image.put("data", new AttributeValue(AttributeType.STRING, "new-data"));
        return image;
    }

    private StreamRecordArbitrary() {}
}

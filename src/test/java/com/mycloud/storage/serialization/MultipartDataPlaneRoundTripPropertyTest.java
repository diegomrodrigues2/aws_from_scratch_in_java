package com.mycloud.storage.serialization;

import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.StorageNodeStatus;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class MultipartDataPlaneRoundTripPropertyTest {

    private final MultipartUploadSerializer uploadSerializer = new MultipartUploadSerializer();
    private final MultipartUploadParser uploadParser = new MultipartUploadParser();
    private final MultipartPartSerializer partSerializer = new MultipartPartSerializer();
    private final MultipartPartParser partParser = new MultipartPartParser();
    private final StorageNodeStatusSerializer statusSerializer = new StorageNodeStatusSerializer();
    private final StorageNodeStatusParser statusParser = new StorageNodeStatusParser();

    @Property(tries = 100)
    void multipartUploadRoundTrip(@ForAll("multipartUpload") MultipartUpload original) {
        assertEqual(original, uploadParser.parse(uploadSerializer.serialize(original)), "MultipartUpload");
    }

    @Property(tries = 100)
    void multipartPartRoundTrip(@ForAll("multipartPart") MultipartPart original) {
        assertEqual(original, partParser.parse(partSerializer.serialize(original)), "MultipartPart");
    }

    @Property(tries = 100)
    void storageNodeStatusRoundTrip(@ForAll("storageNodeStatus") StorageNodeStatus original) {
        assertEqual(original, statusParser.parse(statusSerializer.serialize(original)), "StorageNodeStatus");
    }

    @Provide Arbitrary<MultipartUpload> multipartUpload() { return StorageArbitraries.multipartUpload(); }
    @Provide Arbitrary<MultipartPart> multipartPart() { return StorageArbitraries.multipartPart(); }
    @Provide Arbitrary<StorageNodeStatus> storageNodeStatus() { return StorageArbitraries.storageNodeStatus(); }

    private void assertEqual(Object expected, Object actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " round-trip failed%nexpected=%s%nactual=%s".formatted(expected, actual));
        }
    }
}

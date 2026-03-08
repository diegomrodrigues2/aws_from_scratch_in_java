package com.mycloud.storage.serialization;

import com.mycloud.storage.metadata.PartitionMap;
import com.mycloud.storage.model.ListObjectsV2Response;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

class MetadataRoundTripPropertyTest {

    private final ObjectHeadSerializer headSerializer = new ObjectHeadSerializer();
    private final ObjectHeadParser headParser = new ObjectHeadParser();
    private final ObjectVersionSerializer versionSerializer = new ObjectVersionSerializer();
    private final ObjectVersionParser versionParser = new ObjectVersionParser();
    private final ListObjectsV2ResponseSerializer listSerializer = new ListObjectsV2ResponseSerializer();
    private final ListObjectsV2ResponseParser listParser = new ListObjectsV2ResponseParser();
    private final PartitionMapSerializer partitionSerializer = new PartitionMapSerializer();
    private final PartitionMapParser partitionParser = new PartitionMapParser();

    @Property(tries = 100)
    void objectHeadRoundTrip(@ForAll("objectHead") ObjectHead original) {
        assertEqual(original, headParser.parse(headSerializer.serialize(original)), "ObjectHead");
    }

    @Property(tries = 100)
    void objectVersionRoundTrip(@ForAll("objectVersion") ObjectVersion original) {
        assertEqual(original, versionParser.parse(versionSerializer.serialize(original)), "ObjectVersion");
    }

    @Property(tries = 100)
    void listObjectsV2ResponseRoundTrip(@ForAll("listObjectsV2Response") ListObjectsV2Response original) {
        assertEqual(original, listParser.parse(listSerializer.serialize(original)), "ListObjectsV2Response");
    }

    @Property(tries = 100)
    void partitionMapRoundTrip(@ForAll("partitionMap") PartitionMap original) {
        assertEqual(original, partitionParser.parse(partitionSerializer.serialize(original)), "PartitionMap");
    }

    @Provide Arbitrary<ObjectHead> objectHead() { return StorageArbitraries.objectHead(); }
    @Provide Arbitrary<ObjectVersion> objectVersion() { return StorageArbitraries.objectVersion(); }
    @Provide Arbitrary<ListObjectsV2Response> listObjectsV2Response() { return StorageArbitraries.listObjectsV2Response(); }
    @Provide Arbitrary<PartitionMap> partitionMap() { return StorageArbitraries.partitionMap(); }

    private void assertEqual(Object expected, Object actual, String label) {
        if (!expected.equals(actual)) {
            throw new AssertionError(label + " round-trip failed%nexpected=%s%nactual=%s".formatted(expected, actual));
        }
    }
}

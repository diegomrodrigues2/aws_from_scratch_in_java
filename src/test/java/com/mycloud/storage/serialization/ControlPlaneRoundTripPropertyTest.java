package com.mycloud.storage.serialization;

import net.jqwik.api.ForAll;
import net.jqwik.api.Property;

class ControlPlaneRoundTripPropertyTest {

    private final BucketDirectoryEntrySerializer bucketSerializer = new BucketDirectoryEntrySerializer();
    private final BucketDirectoryEntryParser bucketParser = new BucketDirectoryEntryParser();
    private final VersioningConfigSerializer versioningSerializer = new VersioningConfigSerializer();
    private final VersioningConfigParser versioningParser = new VersioningConfigParser();

    @Property(tries = 100)
    void bucketDirectoryEntryRoundTrip(@ForAll("bucketDirectoryEntry") com.mycloud.storage.model.BucketDirectoryEntry original) {
        String json = bucketSerializer.serialize(original);
        com.mycloud.storage.model.BucketDirectoryEntry parsed = bucketParser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError("BucketDirectoryEntry round-trip failed%nexpected=%s%nactual=%s%njson=%s"
                    .formatted(original, parsed, json));
        }
    }

    @Property(tries = 100)
    void versioningConfigRoundTrip(@ForAll("versioningConfig") com.mycloud.storage.model.VersioningConfig original) {
        String json = versioningSerializer.serialize(original);
        com.mycloud.storage.model.VersioningConfig parsed = versioningParser.parse(json);
        if (!original.equals(parsed)) {
            throw new AssertionError("VersioningConfig round-trip failed%nexpected=%s%nactual=%s%njson=%s"
                    .formatted(original, parsed, json));
        }
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<com.mycloud.storage.model.BucketDirectoryEntry> bucketDirectoryEntry() {
        return StorageArbitraries.bucketDirectoryEntry();
    }

    @net.jqwik.api.Provide
    net.jqwik.api.Arbitrary<com.mycloud.storage.model.VersioningConfig> versioningConfig() {
        return StorageArbitraries.versioningConfig();
    }
}

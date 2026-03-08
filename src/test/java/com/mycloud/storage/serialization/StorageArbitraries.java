package com.mycloud.storage.serialization;

import com.mycloud.storage.metadata.PartitionMap;
import com.mycloud.storage.model.BucketDirectoryEntry;
import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.LifecycleRule;
import com.mycloud.storage.model.ListObjectsV2Response;
import com.mycloud.storage.model.MetadataPartition;
import com.mycloud.storage.model.MultipartPart;
import com.mycloud.storage.model.MultipartUpload;
import com.mycloud.storage.model.ObjectHead;
import com.mycloud.storage.model.ObjectVersion;
import com.mycloud.storage.model.Replica;
import com.mycloud.storage.model.ReplicationGroup;
import com.mycloud.storage.model.ReplicationRule;
import com.mycloud.storage.model.StorageNodeStatus;
import com.mycloud.storage.model.VersioningConfig;
import com.mycloud.storage.model.enums.BucketStatus;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.MultipartUploadState;
import com.mycloud.storage.model.enums.NodeHealth;
import com.mycloud.storage.model.enums.ObjectVersionState;
import com.mycloud.storage.model.enums.OperationType;
import com.mycloud.storage.model.enums.ReplicaRole;
import com.mycloud.storage.model.enums.ReplicaStatus;
import com.mycloud.storage.model.enums.ReplicationStatus;
import com.mycloud.storage.model.enums.SplitState;
import com.mycloud.storage.model.enums.StorageClass;
import com.mycloud.storage.model.enums.VersioningState;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Combinators;

import java.util.List;
import java.util.Map;

final class StorageArbitraries {

    private StorageArbitraries() {}

    static Arbitrary<BucketDirectoryEntry> bucketDirectoryEntry() {
        return Combinators.combine(
                token("bucket-"),
                token("bucket-id-"),
                token("tenant-"),
                region(),
                Arbitraries.of(VersioningState.values()),
                optionalAlpha(8),
                optionalAlpha(8),
                Arbitraries.of(BucketStatus.values())
        ).as(BucketEntrySeed::new).flatMap(seed ->
                longValue().map(createdAt -> new BucketDirectoryEntry(
                        seed.bucketName,
                        seed.bucketId,
                        seed.ownerTenantId,
                        seed.homeRegion,
                        seed.versioningState,
                        seed.lifecycleCfgRef,
                        seed.replicationCfgRef,
                        seed.status,
                        createdAt
                )));
    }

    static Arbitrary<VersioningConfig> versioningConfig() {
        return Combinators.combine(
                token("bucket-id-"),
                Arbitraries.of(VersioningState.values()),
                longValue()
        ).as(VersioningConfig::new);
    }

    static Arbitrary<ObjectHead> objectHead() {
        return Combinators.combine(
                token("bucket-id-"),
                key(),
                token("version-"),
                bool(),
                token("etag-"),
                Arbitraries.of(ChecksumAlgorithm.values()).injectNull(0.25),
                optionalAlphaNum(16),
                Arbitraries.longs().between(0, 10_000_000)
        ).as(ObjectHeadSeed::new).flatMap(seed ->
                Arbitraries.of(StorageClass.values()).flatMap(storageClass ->
                        longValue().map(lastModifiedHlc -> new ObjectHead(
                                seed.bucketId,
                                seed.objectKey,
                                seed.currentVersionId,
                                seed.deletedCurrent,
                                seed.etag,
                                seed.checksumAlg,
                                seed.checksumValue,
                                seed.sizeBytes,
                                storageClass,
                                lastModifiedHlc
                        ))));
    }

    static Arbitrary<ObjectVersion> objectVersion() {
        Arbitrary<ObjectVersionLeft> left = Combinators.combine(
                token("bucket-id-"),
                key(),
                token("version-"),
                Arbitraries.of(ObjectVersionState.values()),
                token("manifest-").injectNull(0.2),
                bool(),
                stringMap(),
                stringMap()
        ).as(ObjectVersionLeft::new);

        Arbitrary<ObjectVersionMiddle> middle = Combinators.combine(
                optionalAlpha(12),
                longValue(),
                region().injectNull(0.2),
                Arbitraries.of(ReplicationStatus.values()),
                token("etag-").injectNull(0.2),
                Arbitraries.of(ChecksumAlgorithm.values()).injectNull(0.25),
                optionalAlphaNum(16),
                Arbitraries.longs().between(0, 10_000_000)
        ).as(ObjectVersionMiddle::new);

        return left.flatMap(leftSeed ->
                middle.flatMap(middleSeed ->
                        Arbitraries.of(StorageClass.values()).flatMap(storageClass ->
                                token("src-version-").injectNull(0.35).map(sourceVersionId ->
                                        new ObjectVersion(
                                                leftSeed.bucketId,
                                                leftSeed.objectKey,
                                                leftSeed.versionId,
                                                leftSeed.state,
                                                leftSeed.manifestId,
                                                leftSeed.deleteMarker,
                                                leftSeed.metadataBlob,
                                                leftSeed.tagsBlob,
                                                middleSeed.aclBlobOrRef,
                                                middleSeed.createdHlc,
                                                middleSeed.sourceRegion,
                                                middleSeed.replicationStatus,
                                                middleSeed.etag,
                                                middleSeed.checksumAlgorithm,
                                                middleSeed.checksumValue,
                                                middleSeed.sizeBytes,
                                                storageClass,
                                                sourceVersionId
                                        )))));
    }

    static Arbitrary<ListObjectsV2Response> listObjectsV2Response() {
        Arbitrary<ListResponseSeed> seed = Combinators.combine(
                token("bucket-"),
                Arbitraries.strings().withChars('a', 'b', '/', '-').ofMaxLength(8),
                Arbitraries.of("", "/"),
                Arbitraries.integers().between(1, 1000),
                bool(),
                token("ct-").injectNull(0.35),
                token("nct-").injectNull(0.35),
                objectHead().list().ofMaxSize(5)
        ).as(ListResponseSeed::new);

        return seed.flatMap(base ->
                Arbitraries.strings().withChars('a', 'b', '/').ofMinLength(1).ofMaxLength(8).list().ofMaxSize(4).flatMap(commonPrefixes ->
                        Arbitraries.integers().between(0, 1000).map(keyCount ->
                                new ListObjectsV2Response(
                                        base.bucketName,
                                        base.prefix,
                                        base.delimiter,
                                        base.maxKeys,
                                        base.truncated,
                                        base.continuationToken,
                                        base.nextContinuationToken,
                                        base.contents,
                                        commonPrefixes,
                                        keyCount
                                ))));
    }

    static Arbitrary<PartitionMap> partitionMap() {
        return metadataPartition().list().ofMinSize(1).ofMaxSize(5).map(PartitionMap::new);
    }

    static Arbitrary<MultipartUpload> multipartUpload() {
        return Combinators.combine(
                token("upload-"),
                token("bucket-id-"),
                key(),
                token("version-").injectNull(0.25),
                Arbitraries.of(ChecksumAlgorithm.values()).injectNull(0.25),
                stringMap(),
                longValue(),
                Arbitraries.of(MultipartUploadState.values())
        ).as(MultipartUpload::new);
    }

    static Arbitrary<MultipartPart> multipartPart() {
        return Combinators.combine(
                token("upload-"),
                Arbitraries.integers().between(1, 10_000),
                token("manifest-"),
                token("etag-").injectNull(0.25),
                optionalAlphaNum(16),
                Arbitraries.longs().between(0, 50_000_000)
        ).as(MultipartPart::new);
    }

    static Arbitrary<StorageNodeStatus> storageNodeStatus() {
        return Combinators.combine(
                token("node-"),
                Arbitraries.of("az-1", "az-2", "az-3"),
                Arbitraries.of(NodeHealth.values()),
                longValue(),
                Arbitraries.longs().between(1, Long.MAX_VALUE / 2),
                Arbitraries.longs().between(0, 1_000_000),
                longValue(),
                longValue()
        ).as(StorageNodeStatus::new);
    }

    static Arbitrary<ChangeLogEntry> changeLogEntry() {
        Arbitrary<ChangeLogSeed> seed = Combinators.combine(
                token("entry-"),
                token("bucket-id-"),
                key(),
                token("version-"),
                Arbitraries.of(OperationType.values()),
                token("manifest-").injectNull(0.25),
                region().injectNull(0.25),
                longValue()
        ).as(ChangeLogSeed::new);

        return seed.flatMap(base ->
                token("shard-").flatMap(shardId ->
                        Arbitraries.longs().between(1, Long.MAX_VALUE / 2).map(sequenceNumber ->
                                new ChangeLogEntry(
                                        base.entryId,
                                        base.bucketId,
                                        base.objectKey,
                                        base.versionId,
                                        base.operationType,
                                        base.manifestRef,
                                        base.sourceRegion,
                                        base.timestampHlc,
                                        shardId,
                                        sequenceNumber
                                ))));
    }

    static Arbitrary<LifecycleRule> lifecycleRule() {
        return Combinators.combine(
                token("rule-"),
                token("bucket-id-"),
                bool(),
                Arbitraries.strings().withChars('a', 'b', '/').ofMaxLength(8),
                stringMap(),
                transition().list().ofMaxSize(4),
                Arbitraries.integers().between(0, 3650),
                Arbitraries.integers().between(0, 3650)
        ).as(LifecycleRule::new);
    }

    static Arbitrary<ReplicationRule> replicationRule() {
        return Combinators.combine(
                token("rule-"),
                token("bucket-id-"),
                token("bucket-id-"),
                region(),
                bool(),
                Arbitraries.strings().withChars('a', 'b', '/').ofMaxLength(8),
                bool(),
                Arbitraries.integers().between(0, 10)
        ).as(ReplicationRule::new);
    }

    private static Arbitrary<MetadataPartition> metadataPartition() {
        return Combinators.combine(
                token("bucket-id-"),
                key(),
                key(),
                token("shard-"),
                longValue(),
                Arbitraries.of(SplitState.values()),
                replicationGroup()
        ).as((bucketId, start, end, shardId, epoch, splitState, group) ->
                new MetadataPartition(
                        bucketId,
                        start.compareTo(end) <= 0 ? start : end,
                        start.compareTo(end) <= 0 ? end : start,
                        shardId,
                        epoch,
                        splitState,
                        group
                ));
    }

    private static Arbitrary<ReplicationGroup> replicationGroup() {
        return Combinators.combine(
                token("group-"),
                token("shard-"),
                replica().list().ofMinSize(1).ofMaxSize(3),
                token("replica-").injectNull(0.3),
                longValue()
        ).as(ReplicationGroup::new);
    }

    private static Arbitrary<Replica> replica() {
        return Combinators.combine(
                token("replica-"),
                token("node-"),
                Arbitraries.of("az-1", "az-2", "az-3"),
                Arbitraries.of(ReplicaRole.values()),
                Arbitraries.of(ReplicaStatus.values()),
                longValue()
        ).as(Replica::new);
    }

    private static Arbitrary<LifecycleRule.Transition> transition() {
        return Combinators.combine(
                Arbitraries.integers().between(0, 3650),
                Arbitraries.of(StorageClass.values())
        ).as(LifecycleRule.Transition::new);
    }

    private static Arbitrary<Map<String, String>> stringMap() {
        return Arbitraries.maps(
                Arbitraries.strings().alpha().ofMinLength(1).ofMaxLength(6),
                Arbitraries.strings().alpha().numeric().ofMaxLength(8)
        ).ofMaxSize(4);
    }

    private static Arbitrary<String> token(String prefix) {
        return Arbitraries.strings().withCharRange('a', 'f').ofMinLength(4).ofMaxLength(8)
                .map(value -> prefix + value);
    }

    private static Arbitrary<String> key() {
        return Arbitraries.strings().withChars('a', 'b', 'c', '/', '-', '0', '1')
                .ofMinLength(1)
                .ofMaxLength(10);
    }

    private static Arbitrary<String> region() {
        return Arbitraries.of("us-east-1", "us-west-2", "sa-east-1");
    }

    private static Arbitrary<String> optionalAlpha(int maxLength) {
        return Arbitraries.strings().alpha().ofMaxLength(maxLength).injectNull(0.3);
    }

    private static Arbitrary<String> optionalAlphaNum(int maxLength) {
        return Arbitraries.strings().alpha().numeric().ofMinLength(0).ofMaxLength(maxLength).injectNull(0.25);
    }

    private static Arbitrary<Long> longValue() {
        return Arbitraries.longs().between(0, Long.MAX_VALUE / 2);
    }

    private static Arbitrary<Boolean> bool() {
        return Arbitraries.of(Boolean.TRUE, Boolean.FALSE);
    }

    private record BucketEntrySeed(
            String bucketName,
            String bucketId,
            String ownerTenantId,
            String homeRegion,
            VersioningState versioningState,
            String lifecycleCfgRef,
            String replicationCfgRef,
            BucketStatus status
    ) {}

    private record ObjectHeadSeed(
            String bucketId,
            String objectKey,
            String currentVersionId,
            boolean deletedCurrent,
            String etag,
            ChecksumAlgorithm checksumAlg,
            String checksumValue,
            long sizeBytes
    ) {}

    private record ObjectVersionLeft(
            String bucketId,
            String objectKey,
            String versionId,
            ObjectVersionState state,
            String manifestId,
            boolean deleteMarker,
            Map<String, String> metadataBlob,
            Map<String, String> tagsBlob
    ) {}

    private record ObjectVersionMiddle(
            String aclBlobOrRef,
            long createdHlc,
            String sourceRegion,
            ReplicationStatus replicationStatus,
            String etag,
            ChecksumAlgorithm checksumAlgorithm,
            String checksumValue,
            long sizeBytes
    ) {}

    private record ListResponseSeed(
            String bucketName,
            String prefix,
            String delimiter,
            int maxKeys,
            boolean truncated,
            String continuationToken,
            String nextContinuationToken,
            List<ObjectHead> contents
    ) {}

    private record ChangeLogSeed(
            String entryId,
            String bucketId,
            String objectKey,
            String versionId,
            OperationType operationType,
            String manifestRef,
            String sourceRegion,
            long timestampHlc
    ) {}
}

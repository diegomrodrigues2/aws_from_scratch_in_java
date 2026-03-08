package com.mycloud.storage.dataplane;

import com.mycloud.storage.exception.BadDigestException;
import com.mycloud.storage.model.StorageNodeStatus;
import com.mycloud.storage.model.enums.ChecksumAlgorithm;
import com.mycloud.storage.model.enums.NodeHealth;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.CRC32;

/**
 * In-memory storage node used by unit and integration tests.
 */
public final class MockStorageNodeAdapter implements StorageNodeAdapter {

    private final ConcurrentHashMap<String, StoredPayload> byManifestId = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, byte[]> chunks = new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, AtomicLong> chunkRefs = new ConcurrentHashMap<>();
    private final long startedAt = System.currentTimeMillis();
    private volatile FailureMode failureMode = FailureMode.NONE;

    @Override
    public WritePayloadResult writePayload(String manifestId, byte[] payload, ChecksumAlgorithm algorithm, String expectedChecksum) {
        Objects.requireNonNull(manifestId, "manifestId must not be null");
        checkFailure();

        byte[] safePayload = payload == null ? new byte[0] : Arrays.copyOf(payload, payload.length);
        ChecksumAlgorithm effectiveAlgorithm = algorithm == null ? ChecksumAlgorithm.SHA256 : algorithm;
        String checksumValue = checksum(effectiveAlgorithm, safePayload);
        if (expectedChecksum != null && !expectedChecksum.equals(checksumValue)) {
            throw new BadDigestException("Checksum mismatch for manifest " + manifestId);
        }

        byte[] storedBytes = failureMode == FailureMode.CORRUPTION ? corruptCopy(safePayload) : safePayload;
        String chunkId = "chunk-" + checksum(ChecksumAlgorithm.SHA256, safePayload);
        chunks.putIfAbsent(chunkId, storedBytes);
        chunkRefs.computeIfAbsent(chunkId, ignored -> new AtomicLong()).incrementAndGet();

        StoredPayload previous = byManifestId.put(manifestId, new StoredPayload(
                manifestId,
                chunkId,
                checksumValue,
                effectiveAlgorithm,
                safePayload.length,
                buildFragments(chunkId, storedBytes),
                checksumValue.equals(checksum(effectiveAlgorithm, storedBytes))
        ));
        if (previous != null) {
            decrementChunkRef(previous.chunkId());
        }
        return new WritePayloadResult(manifestId, quoteEtag(checksumValue), checksumValue, safePayload.length);
    }

    @Override
    public byte[] readPayload(String manifestId) {
        checkFailure();
        StoredPayload payload = getStoredPayload(manifestId);
        if (!verifyIntegrity(manifestId) && !repairPayload(manifestId)) {
            throw new IllegalStateException("Payload integrity check failed for manifest " + manifestId);
        }
        return Arrays.copyOf(chunks.get(payload.chunkId()), (int) payload.sizeBytes());
    }

    @Override
    public byte[] readPayloadRange(String manifestId, long offset, long length) {
        byte[] payload = readPayload(manifestId);
        if (offset < 0 || length < 0 || offset > payload.length) {
            throw new IllegalArgumentException("Invalid range offset=" + offset + ", length=" + length);
        }
        int endExclusive = (int) Math.min(payload.length, offset + length);
        return Arrays.copyOfRange(payload, (int) offset, endExclusive);
    }

    @Override
    public void deletePayload(String manifestId) {
        StoredPayload removed = byManifestId.remove(manifestId);
        if (removed != null) {
            decrementChunkRef(removed.chunkId());
        }
    }

    @Override
    public PayloadStatus getPayloadStatus(String manifestId) {
        StoredPayload payload = byManifestId.get(manifestId);
        if (payload == null) {
            return new PayloadStatus(manifestId, false, 0L, null);
        }
        return new PayloadStatus(manifestId, true, payload.sizeBytes(), payload.checksumValue());
    }

    @Override
    public boolean verifyIntegrity(String manifestId) {
        StoredPayload payload = byManifestId.get(manifestId);
        if (payload == null) {
            return false;
        }
        byte[] stored = chunks.get(payload.chunkId());
        return stored != null && payload.checksumValue().equals(checksum(payload.algorithm(), stored));
    }

    public void setFailureMode(FailureMode failureMode) {
        this.failureMode = failureMode == null ? FailureMode.NONE : failureMode;
    }

    public FailureMode getFailureMode() {
        return failureMode;
    }

    public void corruptPayload(String manifestId) {
        StoredPayload payload = getStoredPayload(manifestId);
        chunks.put(payload.chunkId(), corruptCopy(chunks.get(payload.chunkId())));
    }

    public StorageNodeStatus snapshotStatus(String nodeId, String availabilityZone) {
        long diskUsage = chunks.values().stream().mapToLong(value -> value.length).sum();
        long totalDisk = Math.max(diskUsage * 2, 1L);
        NodeHealth health = failureMode == FailureMode.TIMEOUT || failureMode == FailureMode.DISK_FULL
                ? NodeHealth.UNHEALTHY
                : NodeHealth.HEALTHY;
        return new StorageNodeStatus(
                nodeId,
                availabilityZone,
                health,
                diskUsage,
                totalDisk,
                chunks.size(),
                System.currentTimeMillis(),
                System.currentTimeMillis() - startedAt
        );
    }

    public Map<String, byte[]> dumpChunks() {
        return Map.copyOf(chunks);
    }

    public Set<String> manifestIds() {
        return Set.copyOf(new LinkedHashSet<>(byManifestId.keySet()));
    }

    public boolean repairPayload(String manifestId) {
        StoredPayload payload = byManifestId.get(manifestId);
        if (payload == null) {
            return false;
        }
        byte[] repaired = ByteArrayOutputStreamCollector.toByteArray(payload.fragments().stream()
                .map(fragment -> Base64.getDecoder().decode(fragment.encodedPayload())));
        chunks.put(payload.chunkId(), repaired);
        return verifyIntegrity(manifestId);
    }

    private void checkFailure() {
        switch (failureMode) {
            case NONE, CORRUPTION -> {
                return;
            }
            case TIMEOUT -> throw new RuntimeException("MockStorageNodeAdapter: simulated timeout");
            case DISK_FULL -> throw new RuntimeException("MockStorageNodeAdapter: simulated disk full");
        }
    }

    private StoredPayload getStoredPayload(String manifestId) {
        StoredPayload payload = byManifestId.get(manifestId);
        if (payload == null) {
            throw new IllegalArgumentException("Unknown manifest: " + manifestId);
        }
        return payload;
    }

    private void decrementChunkRef(String chunkId) {
        AtomicLong refs = chunkRefs.get(chunkId);
        if (refs == null) {
            return;
        }
        if (refs.decrementAndGet() <= 0) {
            chunkRefs.remove(chunkId);
            chunks.remove(chunkId);
        }
    }

    private List<Fragment> buildFragments(String chunkId, byte[] payload) {
        List<Fragment> fragments = new ArrayList<>();
        int fragmentCount = 9;
        int fragmentSize = Math.max(1, (int) Math.ceil(payload.length / (double) fragmentCount));
        for (int index = 0; index < fragmentCount; index++) {
            int start = Math.min(payload.length, index * fragmentSize);
            int end = Math.min(payload.length, start + fragmentSize);
            byte[] slice = Arrays.copyOfRange(payload, start, end);
            fragments.add(new Fragment(
                    chunkId + "-fragment-" + index,
                    "az-" + ((index % 3) + 1),
                    Base64.getEncoder().encodeToString(slice)
            ));
        }
        return List.copyOf(fragments);
    }

    private byte[] corruptCopy(byte[] payload) {
        byte[] corrupted = Arrays.copyOf(payload, payload.length);
        if (corrupted.length == 0) {
            return "corrupted".getBytes(StandardCharsets.UTF_8);
        }
        corrupted[0] = (byte) (corrupted[0] ^ 0x01);
        return corrupted;
    }

    private String quoteEtag(String value) {
        return "\"" + value + "\"";
    }

    private String checksum(ChecksumAlgorithm algorithm, byte[] payload) {
        return switch (algorithm) {
            case CRC32, CRC32C -> {
                CRC32 crc32 = new CRC32();
                crc32.update(payload);
                yield Long.toHexString(crc32.getValue());
            }
            case SHA1 -> digest("SHA-1", payload);
            case SHA256 -> digest("SHA-256", payload);
        };
    }

    private String digest(String algorithm, byte[] payload) {
        try {
            MessageDigest digest = MessageDigest.getInstance(algorithm);
            return HexFormat.of().formatHex(digest.digest(payload));
        } catch (Exception e) {
            throw new IllegalStateException("Unable to compute digest", e);
        }
    }

    public record Fragment(String fragmentId, String availabilityZone, String encodedPayload) {}

    private record StoredPayload(
            String manifestId,
            String chunkId,
            String checksumValue,
            ChecksumAlgorithm algorithm,
            long sizeBytes,
            List<Fragment> fragments,
            boolean healthy
    ) {}

    private static final class ByteArrayOutputStreamCollector {
        private ByteArrayOutputStreamCollector() {}

        private static byte[] toByteArray(java.util.stream.Stream<byte[]> slices) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            slices.forEach(out::writeBytes);
            return out.toByteArray();
        }
    }
}

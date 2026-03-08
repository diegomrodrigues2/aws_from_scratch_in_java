package com.mycloud.compute.storage;

import com.mycloud.compute.repository.ImageRepository;
import com.mycloud.compute.repository.VolumeRepository;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Manages the lifecycle of Volumes and resolves BlockDeviceMappings into concrete Volumes.
 *
 * <p>Key invariants enforced:
 * <ul>
 *   <li>A Volume may be attached to at most one instance at a time (Req 6.4).</li>
 *   <li>A Volume may only be attached to an instance in the same AZ (Req 6.5).</li>
 *   <li>On termination, volumes with {@code deleteOnTermination=true} are deleted;
 *       others are detached and preserved (Req 6.3).</li>
 *   <li>Referenced volumes that do not exist or are unavailable cause rejection (Req 6.11).</li>
 * </ul>
 *
 * Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.11
 */
public final class StorageService {

    private final VolumeRepository volumeRepository;
    private final ImageRepository imageRepository;

    public StorageService(VolumeRepository volumeRepository, ImageRepository imageRepository) {
        this.volumeRepository = Objects.requireNonNull(volumeRepository, "volumeRepository must not be null");
        this.imageRepository = Objects.requireNonNull(imageRepository, "imageRepository must not be null");
    }

    /**
     * Resolves a list of BlockDeviceMappings into concrete Volumes and attaches them to the instance.
     *
     * <p>For each mapping:
     * <ul>
     *   <li>If {@code volumeId} is set: look up the existing volume, validate it is AVAILABLE
     *       and in the same AZ, then attach it.</li>
     *   <li>If {@code snapshotId} is set (and no volumeId): create a new volume from the snapshot
     *       (treated as an image-backed root disk).</li>
     *   <li>Otherwise: create a new empty volume with the specified size.</li>
     * </ul>
     *
     * @param instanceId         the instance to attach volumes to
     * @param availabilityZone   the AZ of the instance
     * @param accountId          the owning account
     * @param blockDeviceMappings the mappings to resolve
     * @return list of resolved and attached Volumes
     * @throws StorageException if any mapping cannot be resolved
     * Requirements: 6.1, 6.2, 6.11
     */
    public List<Volume> resolveAndAttach(String instanceId, String availabilityZone,
                                         String accountId,
                                         List<BlockDeviceMapping> blockDeviceMappings)
            throws StorageException {

        List<Volume> resolved = new ArrayList<>();

        for (BlockDeviceMapping mapping : blockDeviceMappings) {
            Volume volume;

            if (mapping.volumeId() != null) {
                volume = attachExistingVolume(mapping.volumeId(), instanceId,
                        availabilityZone, mapping.deviceName());
            } else if (mapping.snapshotId() != null) {
                volume = createVolumeFromSnapshot(mapping, instanceId, availabilityZone, accountId);
            } else {
                volume = createEmptyVolume(mapping, instanceId, availabilityZone, accountId);
            }

            resolved.add(volume);
        }

        return List.copyOf(resolved);
    }

    /**
     * Creates a root-disk Volume backed by the given Image.
     *
     * @param image            the source image
     * @param instanceId       the instance to attach to
     * @param availabilityZone the AZ of the instance
     * @param accountId        the owning account
     * @param deviceName       device name (e.g. "/dev/sda1")
     * @return the created and attached Volume
     * Requirements: 6.2, 6.3
     */
    public Volume createRootVolume(Image image, String instanceId,
                                   String availabilityZone, String accountId,
                                   String deviceName) {
        Volume volume = new Volume(
                generateVolumeId(),
                accountId,
                availabilityZone,
                image.sizeGB(),
                "gp2",
                instanceId,
                deviceName,
                VolumeState.IN_USE,
                image.imageId(),
                System.currentTimeMillis()
        );
        volumeRepository.save(volume);
        return volume;
    }

    /**
     * Detaches a Volume from its instance without deleting it.
     *
     * @param volumeId the volume to detach
     * Requirements: 6.2
     */
    public void detachVolume(String volumeId) {
        volumeRepository.findById(volumeId).ifPresent(v -> {
            Volume detached = new Volume(
                    v.volumeId(), v.accountId(), v.availabilityZone(),
                    v.sizeGB(), v.volumeType(),
                    null, null,
                    VolumeState.AVAILABLE,
                    v.sourceImageId(), v.createdAt()
            );
            volumeRepository.save(detached);
        });
    }

    /**
     * Handles instance termination: deletes volumes with {@code deleteOnTermination=true},
     * detaches and preserves the rest.
     *
     * @param instanceId          the terminating instance
     * @param blockDeviceMappings the original mappings (carry the deleteOnTermination flag)
     * Requirements: 6.3, 6.4
     */
    public void handleTermination(String instanceId, List<BlockDeviceMapping> blockDeviceMappings) {
        List<Volume> attached = volumeRepository.findByInstanceId(instanceId);

        for (Volume volume : attached) {
            boolean shouldDelete = blockDeviceMappings.stream()
                    .filter(m -> volume.deviceName() != null
                            && volume.deviceName().equals(m.deviceName()))
                    .findFirst()
                    .map(BlockDeviceMapping::deleteOnTermination)
                    .orElse(false);

            if (shouldDelete) {
                Volume deleted = new Volume(
                        volume.volumeId(), volume.accountId(), volume.availabilityZone(),
                        volume.sizeGB(), volume.volumeType(),
                        null, null,
                        VolumeState.DELETED,
                        volume.sourceImageId(), volume.createdAt()
                );
                volumeRepository.save(deleted);
                volumeRepository.delete(volume.volumeId());
            } else {
                detachVolume(volume.volumeId());
            }
        }
    }

    // ── Private helpers ───────────────────────────────────────────────────────

    private Volume attachExistingVolume(String volumeId, String instanceId,
                                        String instanceAz, String deviceName)
            throws StorageException {

        Volume volume = volumeRepository.findById(volumeId)
                .orElseThrow(() -> new StorageException(
                        "Volume '" + volumeId + "' not found."));

        if (volume.state() != VolumeState.AVAILABLE) {
            throw new StorageException(
                    "Volume '" + volumeId + "' is not available (state=" + volume.state() + ").");
        }

        if (!volume.availabilityZone().equals(instanceAz)) {
            throw new StorageException(
                    "Volume '" + volumeId + "' is in AZ '" + volume.availabilityZone()
                            + "' but instance is in AZ '" + instanceAz + "'.");
        }

        if (volume.attachedInstanceId() != null) {
            throw new StorageException(
                    "Volume '" + volumeId + "' is already attached to instance '"
                            + volume.attachedInstanceId() + "'.");
        }

        Volume attached = new Volume(
                volume.volumeId(), volume.accountId(), volume.availabilityZone(),
                volume.sizeGB(), volume.volumeType(),
                instanceId, deviceName,
                VolumeState.IN_USE,
                volume.sourceImageId(), volume.createdAt()
        );
        volumeRepository.save(attached);
        return attached;
    }

    private Volume createVolumeFromSnapshot(BlockDeviceMapping mapping, String instanceId,
                                             String availabilityZone, String accountId) {
        Volume volume = new Volume(
                generateVolumeId(),
                accountId,
                availabilityZone,
                mapping.sizeGB(),
                mapping.volumeType() != null ? mapping.volumeType() : "gp2",
                instanceId,
                mapping.deviceName(),
                VolumeState.IN_USE,
                mapping.snapshotId(),
                System.currentTimeMillis()
        );
        volumeRepository.save(volume);
        return volume;
    }

    private Volume createEmptyVolume(BlockDeviceMapping mapping, String instanceId,
                                      String availabilityZone, String accountId) {
        Volume volume = new Volume(
                generateVolumeId(),
                accountId,
                availabilityZone,
                mapping.sizeGB(),
                mapping.volumeType() != null ? mapping.volumeType() : "gp2",
                instanceId,
                mapping.deviceName(),
                VolumeState.IN_USE,
                null,
                System.currentTimeMillis()
        );
        volumeRepository.save(volume);
        return volume;
    }

    private static String generateVolumeId() {
        return "vol-" + UUID.randomUUID().toString().replace("-", "").substring(0, 17);
    }
}

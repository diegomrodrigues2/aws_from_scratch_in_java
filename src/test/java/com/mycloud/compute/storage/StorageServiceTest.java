package com.mycloud.compute.storage;

import com.mycloud.compute.repository.ImageRepository;
import com.mycloud.compute.repository.InMemoryImageRepository;
import com.mycloud.compute.repository.InMemoryVolumeRepository;
import com.mycloud.compute.repository.VolumeRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link StorageService}.
 * Requirements: 6.1, 6.4, 6.5, 6.6, 6.11
 */
class StorageServiceTest {

    private static final String ACCOUNT_ID = "acc-001";
    private static final String INSTANCE_ID = "i-abc123";
    private static final String AZ = "us-east-1a";

    private VolumeRepository volumeRepository;
    private ImageRepository imageRepository;
    private StorageService storageService;

    @BeforeEach
    void setUp() {
        volumeRepository = new InMemoryVolumeRepository();
        imageRepository = new InMemoryImageRepository();
        storageService = new StorageService(volumeRepository, imageRepository);
    }

    // ── 1. Resolve BlockDeviceMapping — new empty volume ─────────────────────

    @Test
    void resolveAndAttach_emptyMapping_createsNewVolume() throws StorageException {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sda1", null, null, 20, "gp2", true);

        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));

        assertEquals(1, volumes.size());
        Volume v = volumes.get(0);
        assertTrue(v.volumeId().startsWith("vol-"), "Volume ID should start with 'vol-'");
        assertEquals(INSTANCE_ID, v.attachedInstanceId());
        assertEquals(AZ, v.availabilityZone());
        assertEquals(VolumeState.IN_USE, v.state());
        assertEquals("/dev/sda1", v.deviceName());
        assertEquals(20, v.sizeGB());
    }

    @Test
    void resolveAndAttach_emptyMapping_persistsVolumeInRepository() throws StorageException {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sda1", null, null, 20, "gp2", true);

        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));

        assertTrue(volumeRepository.findById(volumes.get(0).volumeId()).isPresent());
    }

    // ── 2. Resolve BlockDeviceMapping — snapshot-backed volume ───────────────

    @Test
    void resolveAndAttach_snapshotMapping_createsVolumeWithSnapshotSource() throws StorageException {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sda1", null, "snap-001", 20, "gp2", true);

        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));

        assertEquals("snap-001", volumes.get(0).sourceImageId());
    }

    // ── 3. Resolve BlockDeviceMapping — existing volume ──────────────────────

    @Test
    void resolveAndAttach_existingAvailableVolume_attachesIt() throws StorageException {
        Volume existing = availableVolume("vol-existing", AZ);
        volumeRepository.save(existing);

        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", "vol-existing", null, 50, "gp2", false);
        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));

        assertEquals("vol-existing", volumes.get(0).volumeId());
        assertEquals(INSTANCE_ID, volumes.get(0).attachedInstanceId());
        assertEquals(VolumeState.IN_USE, volumes.get(0).state());
    }

    // ── 4. Reject volume already attached to another instance ────────────────

    @Test
    void resolveAndAttach_volumeAlreadyAttached_throwsStorageException() {
        Volume inUse = new Volume("vol-busy", ACCOUNT_ID, AZ, 50, "gp2",
                "i-other", "/dev/sdb", VolumeState.IN_USE, null, System.currentTimeMillis());
        volumeRepository.save(inUse);

        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", "vol-busy", null, 50, "gp2", false);

        StorageException ex = assertThrows(StorageException.class,
                () -> storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping)));

        assertTrue(ex.getMessage().contains("vol-busy"));
    }

    // ── 5. Reject volume in different AZ ─────────────────────────────────────

    @Test
    void resolveAndAttach_volumeInDifferentAz_throwsStorageException() {
        Volume wrongAz = availableVolume("vol-wrong-az", "us-west-2a");
        volumeRepository.save(wrongAz);

        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", "vol-wrong-az", null, 50, "gp2", false);

        StorageException ex = assertThrows(StorageException.class,
                () -> storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping)));

        assertTrue(ex.getMessage().contains("vol-wrong-az"));
        assertTrue(ex.getMessage().contains("us-west-2a") || ex.getMessage().contains(AZ));
    }

    // ── 6. Reject volume that does not exist ─────────────────────────────────

    @Test
    void resolveAndAttach_nonExistentVolume_throwsStorageException() {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", "vol-ghost", null, 50, "gp2", false);

        StorageException ex = assertThrows(StorageException.class,
                () -> storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping)));

        assertTrue(ex.getMessage().contains("vol-ghost"));
    }

    // ── 7. Reject volume that is not AVAILABLE ────────────────────────────────

    @Test
    void resolveAndAttach_volumeNotAvailable_throwsStorageException() {
        Volume deleting = new Volume("vol-deleting", ACCOUNT_ID, AZ, 50, "gp2",
                null, null, VolumeState.DELETING, null, System.currentTimeMillis());
        volumeRepository.save(deleting);

        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", "vol-deleting", null, 50, "gp2", false);

        StorageException ex = assertThrows(StorageException.class,
                () -> storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping)));

        assertTrue(ex.getMessage().contains("vol-deleting"));
    }

    // ── 8. handleTermination — deleteOnTermination=true deletes volume ────────

    @Test
    void handleTermination_deleteOnTerminationTrue_deletesVolume() throws StorageException {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sda1", null, null, 20, "gp2", true);
        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));
        String volumeId = volumes.get(0).volumeId();

        storageService.handleTermination(INSTANCE_ID, List.of(mapping));

        assertTrue(volumeRepository.findById(volumeId).isEmpty(),
                "Volume with deleteOnTermination=true should be deleted");
    }

    // ── 9. handleTermination — deleteOnTermination=false preserves volume ─────

    @Test
    void handleTermination_deleteOnTerminationFalse_preservesVolume() throws StorageException {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", null, null, 50, "gp2", false);
        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));
        String volumeId = volumes.get(0).volumeId();

        storageService.handleTermination(INSTANCE_ID, List.of(mapping));

        assertTrue(volumeRepository.findById(volumeId).isPresent(),
                "Volume with deleteOnTermination=false should be preserved");
        assertEquals(VolumeState.AVAILABLE, volumeRepository.findById(volumeId).get().state(),
                "Preserved volume should be AVAILABLE after detach");
    }

    // ── 10. handleTermination — detached volume has no instanceId ─────────────

    @Test
    void handleTermination_deleteOnTerminationFalse_detachesFromInstance() throws StorageException {
        BlockDeviceMapping mapping = new BlockDeviceMapping("/dev/sdb", null, null, 50, "gp2", false);
        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID, List.of(mapping));
        String volumeId = volumes.get(0).volumeId();

        storageService.handleTermination(INSTANCE_ID, List.of(mapping));

        Volume preserved = volumeRepository.findById(volumeId).orElseThrow();
        assertNull(preserved.attachedInstanceId(), "Detached volume should have null instanceId");
    }

    // ── 11. createRootVolume ──────────────────────────────────────────────────

    @Test
    void createRootVolume_createsVolumeWithImageSource() {
        Image image = new Image("ami-001", "linux", "Linux AMI", "x86_64", 8, "owner-1",
                System.currentTimeMillis());

        Volume root = storageService.createRootVolume(image, INSTANCE_ID, AZ, ACCOUNT_ID, "/dev/sda1");

        assertEquals("ami-001", root.sourceImageId());
        assertEquals(8, root.sizeGB());
        assertEquals(INSTANCE_ID, root.attachedInstanceId());
        assertEquals(VolumeState.IN_USE, root.state());
        assertEquals("/dev/sda1", root.deviceName());
    }

    // ── 12. Multiple mappings resolved atomically ─────────────────────────────

    @Test
    void resolveAndAttach_multipleMappings_allResolved() throws StorageException {
        BlockDeviceMapping root = new BlockDeviceMapping("/dev/sda1", null, null, 20, "gp2", true);
        BlockDeviceMapping data = new BlockDeviceMapping("/dev/sdb", null, null, 100, "gp2", false);

        List<Volume> volumes = storageService.resolveAndAttach(INSTANCE_ID, AZ, ACCOUNT_ID,
                List.of(root, data));

        assertEquals(2, volumes.size());
        assertTrue(volumes.stream().allMatch(v -> v.attachedInstanceId().equals(INSTANCE_ID)));
    }

    // ── Helpers ───────────────────────────────────────────────────────────────

    private Volume availableVolume(String volumeId, String az) {
        return new Volume(volumeId, ACCOUNT_ID, az, 50, "gp2",
                null, null, VolumeState.AVAILABLE, null, System.currentTimeMillis());
    }
}

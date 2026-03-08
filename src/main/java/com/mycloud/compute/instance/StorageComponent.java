package com.mycloud.compute.instance;

import com.mycloud.compute.storage.BlockDeviceMapping;
import com.mycloud.compute.storage.Volume;

import java.util.List;

/**
 * Encapsulates the storage configuration of an instance:
 * the BlockDeviceMappings declared at launch and the resolved Volumes.
 */
public final class StorageComponent {

    private final List<BlockDeviceMapping> blockDeviceMappings;
    private final List<Volume> volumes;

    public StorageComponent(List<BlockDeviceMapping> blockDeviceMappings, List<Volume> volumes) {
        if (blockDeviceMappings == null || blockDeviceMappings.isEmpty())
            throw new IllegalArgumentException("blockDeviceMappings must not be null or empty");
        if (volumes == null)
            throw new IllegalArgumentException("volumes must not be null");
        this.blockDeviceMappings = List.copyOf(blockDeviceMappings);
        this.volumes = List.copyOf(volumes);
    }

    public List<BlockDeviceMapping> getBlockDeviceMappings() { return blockDeviceMappings; }
    public List<Volume> getVolumes() { return volumes; }

    @Override
    public String toString() {
        return "StorageComponent{mappings=" + blockDeviceMappings.size() + ", volumes=" + volumes.size() + "}";
    }
}

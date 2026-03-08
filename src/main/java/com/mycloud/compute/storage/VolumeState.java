package com.mycloud.compute.storage;

/** Lifecycle state of a block storage volume. */
public enum VolumeState {
    AVAILABLE,
    IN_USE,
    DELETING,
    DELETED
}

#include "StorageNodeStatus.h"

bool StorageNodeStatus::operator==(const StorageNodeStatus& other) const {
    return nodeId == other.nodeId
        && availabilityZone == other.availabilityZone
        && health == other.health
        && diskUsageBytes == other.diskUsageBytes
        && walSizeBytes == other.walSizeBytes
        && lastCheckpointLsn == other.lastCheckpointLsn
        && uptimeMs == other.uptimeMs;
}

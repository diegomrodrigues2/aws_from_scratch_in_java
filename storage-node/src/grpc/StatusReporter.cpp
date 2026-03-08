#include "grpc/StatusReporter.h"

StatusReporter::StatusReporter(const std::string& nodeId,
                               const std::string& availabilityZone,
                               std::shared_ptr<WriteAheadLog> wal,
                               std::shared_ptr<CrashRecoveryManager> recovery)
    : nodeId_(nodeId)
    , availabilityZone_(availabilityZone)
    , wal_(std::move(wal))
    , recovery_(std::move(recovery))
    , startTime_(std::chrono::steady_clock::now())
{
    health_.store(NodeHealth::STARTING);
}

StorageNodeStatus StatusReporter::getStatus() const {
    const int64_t walSizeBytes = wal_->sizeBytes();
    const auto elapsed = std::chrono::steady_clock::now() - startTime_;
    const int64_t uptimeMs =
        std::chrono::duration_cast<std::chrono::milliseconds>(elapsed).count();

    StorageNodeStatus status;
    status.nodeId            = nodeId_;
    status.availabilityZone  = availabilityZone_;
    status.health            = health_.load();
    status.walSizeBytes      = walSizeBytes;
    status.diskUsageBytes    = walSizeBytes;  // simplified: WAL size as proxy for disk usage
    status.lastCheckpointLsn = recovery_->lastCheckpointLsn();
    status.uptimeMs          = uptimeMs;
    return status;
}

void StatusReporter::setHealth(NodeHealth health) {
    health_.store(health);
}

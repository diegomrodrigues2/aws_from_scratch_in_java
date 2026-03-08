#include "grpc/StorageNodeServiceImpl.h"
#include "model/StorageNodeStatus.h"
#include "model/WalEntry.h"
#include "model/Types.h"

#include <iostream>
#include <stdexcept>

// ---------------------------------------------------------------------------
// Constructor
// ---------------------------------------------------------------------------

StorageNodeServiceImpl::StorageNodeServiceImpl(std::shared_ptr<WriteAheadLog> wal,
                                               std::shared_ptr<BTreeStore> btree,
                                               std::shared_ptr<CrashRecoveryManager> recovery,
                                               std::shared_ptr<StatusReporter> status)
    : wal_(std::move(wal))
    , btree_(std::move(btree))
    , recovery_(std::move(recovery))
    , status_(std::move(status))
{
    ready_.store(false);
}

void StorageNodeServiceImpl::setReady(bool ready) {
    ready_.store(ready);
}

// ---------------------------------------------------------------------------
// Helper: translate C++ exceptions to gRPC status codes
// ---------------------------------------------------------------------------

namespace {

grpc::Status exceptionToStatus(const std::exception& e) {
    const std::string msg = e.what();
    if (msg.find("DATA_LOSS") != std::string::npos) {
        return grpc::Status(grpc::StatusCode::DATA_LOSS, msg);
    }
    return grpc::Status(grpc::StatusCode::INTERNAL, msg);
}

} // anonymous namespace

// ---------------------------------------------------------------------------
// RPC implementations
// ---------------------------------------------------------------------------

grpc::Status StorageNodeServiceImpl::AppendWAL(grpc::ServerContext* /*ctx*/,
                                               const storagenode::AppendWalRequest* req,
                                               google::protobuf::Empty* /*resp*/) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        if (req->entry().partition_key().empty()) {
            return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT,
                                "partition_key must not be empty");
        }
        WalEntry entry = fromProto(req->entry());
        wal_->append(entry);
        std::cerr << "[StorageNodeServiceImpl] INFO: AppendWAL OK\n";
        return grpc::Status::OK;
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: AppendWAL INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: AppendWAL NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: AppendWAL ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::ReadWAL(grpc::ServerContext* /*ctx*/,
                                             const storagenode::ReadWalRequest* req,
                                             storagenode::ReadWalResponse* resp) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        WalEntry entry = wal_->read(req->lsn());
        *resp->mutable_entry() = toProto(entry);
        std::cerr << "[StorageNodeServiceImpl] INFO: ReadWAL OK\n";
        return grpc::Status::OK;
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: ReadWAL NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: ReadWAL INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: ReadWAL ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::PutItem(grpc::ServerContext* /*ctx*/,
                                             const storagenode::PutItemRequest* req,
                                             google::protobuf::Empty* /*resp*/) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        if (req->partition_key().empty()) {
            return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT,
                                "partition_key must not be empty");
        }
        BTreeStore::AttributeMap attrs;
        for (const auto& [name, avProto] : req->item()) {
            attrs[name] = fromProto(avProto);
        }
        btree_->put(req->partition_key(), req->sort_key(), attrs);
        std::cerr << "[StorageNodeServiceImpl] INFO: PutItem OK\n";
        return grpc::Status::OK;
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: PutItem INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: PutItem NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: PutItem ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::GetItem(grpc::ServerContext* /*ctx*/,
                                             const storagenode::GetItemRequest* req,
                                             storagenode::GetItemResponse* resp) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        auto result = btree_->get(req->partition_key(), req->sort_key());
        if (!result.has_value()) {
            resp->mutable_result()->set_found(false);
        } else {
            *resp->mutable_result() = toProto(result.value());
        }
        std::cerr << "[StorageNodeServiceImpl] INFO: GetItem OK\n";
        return grpc::Status::OK;
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: GetItem NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: GetItem INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: GetItem ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::DeleteItem(grpc::ServerContext* /*ctx*/,
                                                const storagenode::DeleteItemRequest* req,
                                                google::protobuf::Empty* /*resp*/) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        btree_->remove(req->partition_key(), req->sort_key());
        std::cerr << "[StorageNodeServiceImpl] INFO: DeleteItem OK\n";
        return grpc::Status::OK;
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: DeleteItem NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: DeleteItem INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: DeleteItem ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::RangeScan(grpc::ServerContext* /*ctx*/,
                                               const storagenode::RangeScanRequest* req,
                                               storagenode::RangeScanResponse* resp) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        const auto& range = req->range();
        auto results = btree_->rangeScan(req->partition_key(),
                                         range.start_key(),
                                         range.end_key());
        for (const auto& item : results) {
            *resp->add_results() = toProto(item);
        }
        std::cerr << "[StorageNodeServiceImpl] INFO: RangeScan OK\n";
        return grpc::Status::OK;
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: RangeScan NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: RangeScan INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: RangeScan ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::GetStatus(grpc::ServerContext* /*ctx*/,
                                               const google::protobuf::Empty* /*req*/,
                                               storagenode::GetStatusResponse* resp) {
    // GetStatus always responds, even during recovery
    try {
        StorageNodeStatus s = status_->getStatus();
        *resp->mutable_status() = toProto(s);
        std::cerr << "[StorageNodeServiceImpl] INFO: GetStatus OK\n";
        return grpc::Status::OK;
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: GetStatus NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: GetStatus INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: GetStatus ERROR\n";
        return exceptionToStatus(e);
    }
}

grpc::Status StorageNodeServiceImpl::Checkpoint(grpc::ServerContext* /*ctx*/,
                                                const google::protobuf::Empty* /*req*/,
                                                google::protobuf::Empty* /*resp*/) {
    if (!ready_.load()) {
        return grpc::Status(grpc::StatusCode::UNAVAILABLE,
                            "Storage engine is recovering, please retry");
    }
    try {
        recovery_->checkpoint();
        std::cerr << "[StorageNodeServiceImpl] INFO: Checkpoint OK\n";
        return grpc::Status::OK;
    } catch (const std::out_of_range& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: Checkpoint NOT_FOUND\n";
        return grpc::Status(grpc::StatusCode::NOT_FOUND, e.what());
    } catch (const std::invalid_argument& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: Checkpoint INVALID_ARGUMENT\n";
        return grpc::Status(grpc::StatusCode::INVALID_ARGUMENT, e.what());
    } catch (const std::exception& e) {
        std::cerr << "[StorageNodeServiceImpl] INFO: Checkpoint ERROR\n";
        return exceptionToStatus(e);
    }
}

// ---------------------------------------------------------------------------
// Conversion helpers
// ---------------------------------------------------------------------------

storagenode::AttributeValueProto StorageNodeServiceImpl::toProto(const AttributeValue& av) {
    storagenode::AttributeValueProto proto;
    switch (av.type) {
        case AttributeType::STRING:
            proto.set_type(storagenode::STRING);
            break;
        case AttributeType::NUMBER:
            proto.set_type(storagenode::NUMBER);
            break;
        case AttributeType::BINARY:
            proto.set_type(storagenode::BINARY);
            break;
    }
    proto.set_value(av.value);
    return proto;
}

AttributeValue StorageNodeServiceImpl::fromProto(const storagenode::AttributeValueProto& proto) {
    AttributeValue av;
    switch (proto.type()) {
        case storagenode::STRING:
            av.type = AttributeType::STRING;
            break;
        case storagenode::NUMBER:
            av.type = AttributeType::NUMBER;
            break;
        case storagenode::BINARY:
            av.type = AttributeType::BINARY;
            break;
        default:
            av.type = AttributeType::STRING;
            break;
    }
    av.value = proto.value();
    return av;
}

storagenode::WalEntryProto StorageNodeServiceImpl::toProto(const WalEntry& entry) {
    storagenode::WalEntryProto proto;
    proto.set_lsn(entry.lsn);
    proto.set_partition_id(entry.partitionId);
    proto.set_partition_key(entry.partitionKey);
    proto.set_sort_key(entry.sortKey);
    proto.set_timestamp(entry.timestamp);
    proto.set_checksum(entry.checksum);

    switch (entry.operationType) {
        case OperationType::PUT_ITEM:
            proto.set_operation_type(storagenode::PUT_ITEM);
            break;
        case OperationType::UPDATE_ITEM:
            proto.set_operation_type(storagenode::UPDATE_ITEM);
            break;
        case OperationType::DELETE_ITEM:
            proto.set_operation_type(storagenode::DELETE_ITEM);
            break;
    }

    for (const auto& [name, av] : entry.item) {
        (*proto.mutable_item())[name] = toProto(av);
    }
    return proto;
}

WalEntry StorageNodeServiceImpl::fromProto(const storagenode::WalEntryProto& proto) {
    WalEntry entry;
    entry.lsn          = proto.lsn();
    entry.partitionId  = proto.partition_id();
    entry.partitionKey = proto.partition_key();
    entry.sortKey      = proto.sort_key();
    entry.timestamp    = proto.timestamp();
    entry.checksum     = proto.checksum();

    switch (proto.operation_type()) {
        case storagenode::PUT_ITEM:
            entry.operationType = OperationType::PUT_ITEM;
            break;
        case storagenode::UPDATE_ITEM:
            entry.operationType = OperationType::UPDATE_ITEM;
            break;
        case storagenode::DELETE_ITEM:
            entry.operationType = OperationType::DELETE_ITEM;
            break;
        default:
            entry.operationType = OperationType::PUT_ITEM;
            break;
    }

    for (const auto& [name, avProto] : proto.item()) {
        entry.item[name] = fromProto(avProto);
    }
    return entry;
}

storagenode::ItemResultProto StorageNodeServiceImpl::toProto(const ItemResult& item) {
    storagenode::ItemResultProto proto;
    proto.set_partition_key(item.partitionKey);
    proto.set_sort_key(item.sortKey);
    proto.set_found(item.found);
    for (const auto& [name, av] : item.attributes) {
        (*proto.mutable_attributes())[name] = toProto(av);
    }
    return proto;
}

storagenode::StorageNodeStatusProto StorageNodeServiceImpl::toProto(const StorageNodeStatus& status) {
    storagenode::StorageNodeStatusProto proto;
    proto.set_node_id(status.nodeId);
    proto.set_availability_zone(status.availabilityZone);
    proto.set_disk_usage_bytes(status.diskUsageBytes);
    proto.set_wal_size_bytes(status.walSizeBytes);
    proto.set_last_checkpoint_lsn(status.lastCheckpointLsn);
    proto.set_uptime_ms(status.uptimeMs);

    switch (status.health) {
        case NodeHealth::HEALTHY:
            proto.set_health(storagenode::HEALTHY);
            break;
        case NodeHealth::UNHEALTHY:
            proto.set_health(storagenode::UNHEALTHY);
            break;
        case NodeHealth::STARTING:
            proto.set_health(storagenode::STARTING);
            break;
        case NodeHealth::STOPPING:
            proto.set_health(storagenode::STOPPING);
            break;
    }
    return proto;
}

#include "WalSerializer.h"

#include <string>

// ---------------------------------------------------------------------------
// Public API
// ---------------------------------------------------------------------------

std::vector<uint8_t> WalSerializer::serialize(const WalEntry& entry) {
    storagenode::WalEntryProto proto;

    proto.set_lsn(entry.lsn);
    proto.set_partition_id(entry.partitionId);
    proto.set_operation_type(toProtoOperationType(entry.operationType));
    proto.set_partition_key(entry.partitionKey);
    proto.set_sort_key(entry.sortKey);
    proto.set_timestamp(entry.timestamp);
    proto.set_checksum(entry.checksum);

    auto* itemMap = proto.mutable_item();
    for (const auto& [name, attrValue] : entry.item) {
        storagenode::AttributeValueProto attrProto;
        attrProto.set_type(toProtoAttributeType(attrValue.type));
        attrProto.set_value(attrValue.value);
        (*itemMap)[name] = std::move(attrProto);
    }

    const std::string serialized = proto.SerializeAsString();
    return std::vector<uint8_t>(serialized.begin(), serialized.end());
}

WalEntry WalSerializer::deserialize(const std::vector<uint8_t>& data) {
    storagenode::WalEntryProto proto;

    if (!proto.ParseFromArray(data.data(), static_cast<int>(data.size()))) {
        throw std::runtime_error("WalSerializer: failed to parse WalEntryProto from binary data");
    }

    WalEntry entry;
    entry.lsn = proto.lsn();
    entry.partitionId = proto.partition_id();
    entry.operationType = fromProtoOperationType(proto.operation_type());
    entry.partitionKey = proto.partition_key();
    entry.sortKey = proto.sort_key();
    entry.timestamp = proto.timestamp();
    entry.checksum = proto.checksum();

    for (const auto& [name, attrProto] : proto.item()) {
        AttributeValue attrValue;
        attrValue.type = fromProtoAttributeType(attrProto.type());
        attrValue.value = attrProto.value();
        entry.item[name] = std::move(attrValue);
    }

    return entry;
}

// ---------------------------------------------------------------------------
// Private helpers
// ---------------------------------------------------------------------------

storagenode::OperationType WalSerializer::toProtoOperationType(OperationType type) {
    switch (type) {
        case OperationType::PUT_ITEM:    return storagenode::PUT_ITEM;
        case OperationType::UPDATE_ITEM: return storagenode::UPDATE_ITEM;
        case OperationType::DELETE_ITEM: return storagenode::DELETE_ITEM;
    }
    return storagenode::OPERATION_TYPE_UNSPECIFIED;
}

OperationType WalSerializer::fromProtoOperationType(storagenode::OperationType type) {
    switch (type) {
        case storagenode::PUT_ITEM:    return OperationType::PUT_ITEM;
        case storagenode::UPDATE_ITEM: return OperationType::UPDATE_ITEM;
        case storagenode::DELETE_ITEM: return OperationType::DELETE_ITEM;
        default:                       return OperationType::PUT_ITEM;
    }
}

storagenode::AttributeType WalSerializer::toProtoAttributeType(AttributeType type) {
    switch (type) {
        case AttributeType::STRING: return storagenode::STRING;
        case AttributeType::NUMBER: return storagenode::NUMBER;
        case AttributeType::BINARY: return storagenode::BINARY;
    }
    return storagenode::ATTRIBUTE_TYPE_UNSPECIFIED;
}

AttributeType WalSerializer::fromProtoAttributeType(storagenode::AttributeType type) {
    switch (type) {
        case storagenode::STRING: return AttributeType::STRING;
        case storagenode::NUMBER: return AttributeType::NUMBER;
        case storagenode::BINARY: return AttributeType::BINARY;
        default:                  return AttributeType::STRING;
    }
}

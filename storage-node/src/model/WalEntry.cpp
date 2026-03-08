#include "WalEntry.h"

bool WalEntry::operator==(const WalEntry& other) const {
    return lsn == other.lsn
        && partitionId == other.partitionId
        && operationType == other.operationType
        && partitionKey == other.partitionKey
        && sortKey == other.sortKey
        && item == other.item
        && timestamp == other.timestamp
        && checksum == other.checksum;
}

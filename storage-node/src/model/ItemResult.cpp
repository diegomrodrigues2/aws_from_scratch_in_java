#include "ItemResult.h"

bool ItemResult::operator==(const ItemResult& other) const {
    return partitionKey == other.partitionKey
        && sortKey == other.sortKey
        && attributes == other.attributes
        && found == other.found;
}

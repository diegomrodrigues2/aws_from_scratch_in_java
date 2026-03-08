#include "SortKeyRange.h"

bool SortKeyRange::operator==(const SortKeyRange& other) const {
    return startKey == other.startKey
        && endKey == other.endKey;
}

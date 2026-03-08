#include "Types.h"

bool AttributeValue::operator==(const AttributeValue& other) const {
    return type == other.type
        && value == other.value;
}

package com.mycloud.dynamodb.model;

import java.util.Objects;

public class AttributeValue {

    private final AttributeType type;
    private final Object value;

    public AttributeValue(AttributeType type, Object value) {
        this.type = Objects.requireNonNull(type, "type must not be null");
        this.value = Objects.requireNonNull(value, "value must not be null");
    }

    public AttributeType getType() {
        return type;
    }

    public Object getValue() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AttributeValue)) return false;
        AttributeValue that = (AttributeValue) o;
        return type == that.type && Objects.equals(value, that.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(type, value);
    }

    @Override
    public String toString() {
        return "AttributeValue{type=" + type + ", value=" + value + "}";
    }
}

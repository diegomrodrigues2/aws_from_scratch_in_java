package com.mycloud.dynamodb.model;

import java.util.Objects;

public class AttributeDefinition {

    private final String attributeName;
    private final AttributeType attributeType;

    public AttributeDefinition(String attributeName, AttributeType attributeType) {
        this.attributeName = Objects.requireNonNull(attributeName, "attributeName must not be null");
        this.attributeType = Objects.requireNonNull(attributeType, "attributeType must not be null");
    }

    public String getAttributeName() {
        return attributeName;
    }

    public AttributeType getAttributeType() {
        return attributeType;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof AttributeDefinition)) return false;
        AttributeDefinition that = (AttributeDefinition) o;
        return Objects.equals(attributeName, that.attributeName) && attributeType == that.attributeType;
    }

    @Override
    public int hashCode() {
        return Objects.hash(attributeName, attributeType);
    }
}

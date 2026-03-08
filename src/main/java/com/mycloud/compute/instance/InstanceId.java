package com.mycloud.compute.instance;

import java.util.Objects;
import java.util.UUID;

/**
 * Value object representing a unique instance identifier.
 * Format: i-{uuid-without-dashes}
 */
public final class InstanceId {

    private static final String PREFIX = "i-";

    private final String value;

    private InstanceId(String value) {
        this.value = Objects.requireNonNull(value, "value must not be null");
    }

    /** Generates a new unique InstanceId with the i- prefix. */
    public static InstanceId generate() {
        return new InstanceId(PREFIX + UUID.randomUUID().toString().replace("-", ""));
    }

    /** Creates an InstanceId from an existing string value. */
    public static InstanceId of(String value) {
        Objects.requireNonNull(value, "value must not be null");
        if (!value.startsWith(PREFIX)) {
            throw new IllegalArgumentException("InstanceId must start with '" + PREFIX + "': " + value);
        }
        return new InstanceId(value);
    }

    public String getValue() {
        return value;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof InstanceId other)) return false;
        return Objects.equals(value, other.value);
    }

    @Override
    public int hashCode() {
        return Objects.hash(value);
    }

    @Override
    public String toString() {
        return value;
    }
}

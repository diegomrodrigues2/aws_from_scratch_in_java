package com.mycloud.dynamodb.model;

import java.util.Objects;

public class ProvisionedThroughput {

    private final long readCapacityUnits;
    private final long writeCapacityUnits;

    public ProvisionedThroughput(long readCapacityUnits, long writeCapacityUnits) {
        if (readCapacityUnits < 1) throw new IllegalArgumentException("readCapacityUnits must be >= 1");
        if (writeCapacityUnits < 1) throw new IllegalArgumentException("writeCapacityUnits must be >= 1");
        this.readCapacityUnits = readCapacityUnits;
        this.writeCapacityUnits = writeCapacityUnits;
    }

    public long getReadCapacityUnits() {
        return readCapacityUnits;
    }

    public long getWriteCapacityUnits() {
        return writeCapacityUnits;
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof ProvisionedThroughput)) return false;
        ProvisionedThroughput that = (ProvisionedThroughput) o;
        return readCapacityUnits == that.readCapacityUnits && writeCapacityUnits == that.writeCapacityUnits;
    }

    @Override
    public int hashCode() {
        return Objects.hash(readCapacityUnits, writeCapacityUnits);
    }
}

package com.mycloud.dynamodb.model;

import java.util.Objects;

public class TokenBucketState {

    private final String tableId;
    private final double availableReadTokens;
    private final double availableWriteTokens;
    private final double maxReadTokens;
    private final double maxWriteTokens;
    private final double readRefillRate;
    private final double writeRefillRate;
    private final long lastRefillTimestamp;

    public TokenBucketState(String tableId, double availableReadTokens, double availableWriteTokens,
                            double maxReadTokens, double maxWriteTokens,
                            double readRefillRate, double writeRefillRate, long lastRefillTimestamp) {
        this.tableId = Objects.requireNonNull(tableId, "tableId must not be null");
        this.availableReadTokens = availableReadTokens;
        this.availableWriteTokens = availableWriteTokens;
        this.maxReadTokens = maxReadTokens;
        this.maxWriteTokens = maxWriteTokens;
        this.readRefillRate = readRefillRate;
        this.writeRefillRate = writeRefillRate;
        this.lastRefillTimestamp = lastRefillTimestamp;
    }

    public String getTableId() { return tableId; }
    public double getAvailableReadTokens() { return availableReadTokens; }
    public double getAvailableWriteTokens() { return availableWriteTokens; }
    public double getMaxReadTokens() { return maxReadTokens; }
    public double getMaxWriteTokens() { return maxWriteTokens; }
    public double getReadRefillRate() { return readRefillRate; }
    public double getWriteRefillRate() { return writeRefillRate; }
    public long getLastRefillTimestamp() { return lastRefillTimestamp; }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof TokenBucketState)) return false;
        TokenBucketState that = (TokenBucketState) o;
        return Double.compare(availableReadTokens, that.availableReadTokens) == 0
                && Double.compare(availableWriteTokens, that.availableWriteTokens) == 0
                && Double.compare(maxReadTokens, that.maxReadTokens) == 0
                && Double.compare(maxWriteTokens, that.maxWriteTokens) == 0
                && Double.compare(readRefillRate, that.readRefillRate) == 0
                && Double.compare(writeRefillRate, that.writeRefillRate) == 0
                && lastRefillTimestamp == that.lastRefillTimestamp
                && Objects.equals(tableId, that.tableId);
    }

    @Override
    public int hashCode() {
        return Objects.hash(tableId, availableReadTokens, availableWriteTokens,
                maxReadTokens, maxWriteTokens, readRefillRate, writeRefillRate, lastRefillTimestamp);
    }
}

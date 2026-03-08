package com.mycloud.compute.repository;

import com.mycloud.compute.metering.UsageRecord;

import java.util.List;

/**
 * Append-only persistence contract for {@link UsageRecord} entities.
 * Records are never updated or deleted after being appended.
 * Requirements: 9.6
 */
public interface UsageRecordRepository {

    /** Appends a usage record. Never updates an existing record. */
    void append(UsageRecord record);

    /** Returns all usage records for the given instance. */
    List<UsageRecord> findByInstanceId(String instanceId);

    /**
     * Returns usage records for the given instance whose time range falls within
     * [startTimestamp, endTimestamp] (inclusive on both ends).
     */
    List<UsageRecord> findByInstanceIdAndTimeRange(String instanceId, long startTimestamp, long endTimestamp);

    /** Returns all usage records for the given account. */
    List<UsageRecord> findByAccountId(String accountId);
}

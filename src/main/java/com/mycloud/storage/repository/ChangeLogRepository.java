package com.mycloud.storage.repository;

import com.mycloud.storage.model.ChangeLogEntry;

import java.util.List;

public interface ChangeLogRepository {
    void append(ChangeLogEntry entry);
    List<ChangeLogEntry> readAfter(String shardId, long afterSequenceNumber, int limit);
    void checkpoint(String consumerId, String shardId, long position);
    long getCheckpoint(String consumerId, String shardId);
    void expireBefore(String shardId, long beforeTimestamp);
}

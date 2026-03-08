package com.mycloud.storage.repository.inmemory;

import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.repository.ChangeLogRepository;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

public final class InMemoryChangeLogRepository implements ChangeLogRepository {

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<ChangeLogEntry>> byShard =
            new ConcurrentHashMap<>();
    private final ConcurrentHashMap<String, Long> checkpoints = new ConcurrentHashMap<>();
    private final long retentionMs;

    public InMemoryChangeLogRepository() {
        this(Duration.ofDays(7).toMillis());
    }

    public InMemoryChangeLogRepository(long retentionMs) {
        this.retentionMs = retentionMs;
    }

    @Override
    public void append(ChangeLogEntry entry) {
        byShard.computeIfAbsent(entry.shardId(), ignored -> new CopyOnWriteArrayList<>()).add(entry);
        expireBefore(entry.shardId(), System.currentTimeMillis() - retentionMs);
    }

    @Override
    public List<ChangeLogEntry> readAfter(String shardId, long afterSequenceNumber, int limit) {
        List<ChangeLogEntry> entries = byShard.getOrDefault(shardId, new CopyOnWriteArrayList<>());
        List<ChangeLogEntry> result = new ArrayList<>();
        for (ChangeLogEntry entry : entries.stream()
                .sorted(Comparator.comparingLong(ChangeLogEntry::sequenceNumber))
                .toList()) {
            if (entry.sequenceNumber() > afterSequenceNumber) {
                result.add(entry);
                if (limit > 0 && result.size() >= limit) {
                    break;
                }
            }
        }
        return result;
    }

    @Override
    public void checkpoint(String consumerId, String shardId, long position) {
        checkpoints.put(consumerId + "|" + shardId, position);
    }

    @Override
    public long getCheckpoint(String consumerId, String shardId) {
        return checkpoints.getOrDefault(consumerId + "|" + shardId, 0L);
    }

    @Override
    public void expireBefore(String shardId, long beforeTimestamp) {
        CopyOnWriteArrayList<ChangeLogEntry> entries = byShard.get(shardId);
        if (entries == null) {
            return;
        }
        entries.removeIf(entry -> entry.timestampHlc() < beforeTimestamp);
    }
}

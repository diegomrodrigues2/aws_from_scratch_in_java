package com.mycloud.dynamodb.repository;

import com.mycloud.dynamodb.model.StreamRecord;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Thread-safe in-memory implementation of StreamRepository with 24-hour expiration.
 * Requirements: 12.1, 12.6
 */
public final class InMemoryStreamRepository implements StreamRepository {

    /** shardId → ordered list of StreamRecords */
    private final ConcurrentHashMap<String, CopyOnWriteArrayList<StreamRecord>> store =
            new ConcurrentHashMap<>();

    @Override
    public void saveRecord(String shardId, StreamRecord record) {
        store.computeIfAbsent(shardId, k -> new CopyOnWriteArrayList<>()).add(record);
    }

    @Override
    public List<StreamRecord> getRecords(String shardId, String afterSequenceNumber, int limit) {
        CopyOnWriteArrayList<StreamRecord> shardRecords = store.get(shardId);
        if (shardRecords == null) {
            return new ArrayList<>();
        }
        boolean skipUntilAfter = afterSequenceNumber != null && !afterSequenceNumber.isEmpty();
        List<StreamRecord> result = new ArrayList<>();
        boolean found = !skipUntilAfter;
        for (StreamRecord record : shardRecords) {
            if (!found) {
                if (record.getSequenceNumber().equals(afterSequenceNumber)) {
                    found = true;
                }
                continue;
            }
            result.add(record);
            if (result.size() >= limit) {
                break;
            }
        }
        return result;
    }

    @Override
    public void expireRecordsBefore(long timestampMillis) {
        for (CopyOnWriteArrayList<StreamRecord> shardRecords : store.values()) {
            List<StreamRecord> expired = shardRecords.stream()
                    .filter(r -> r.getTimestamp() < timestampMillis)
                    .collect(Collectors.toList());
            shardRecords.removeAll(expired);
        }
    }
}

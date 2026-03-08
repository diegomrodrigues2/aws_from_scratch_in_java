package com.mycloud.compute.repository;

import com.mycloud.compute.metering.UsageRecord;

import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.stream.Collectors;

/**
 * Thread-safe append-only in-memory implementation of {@link UsageRecordRepository}.
 * Uses {@link ConcurrentHashMap} with {@link CopyOnWriteArrayList} per instanceId.
 * Requirements: 9.6
 */
public final class InMemoryUsageRecordRepository implements UsageRecordRepository {

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<UsageRecord>> store =
            new ConcurrentHashMap<>();

    @Override
    public void append(UsageRecord record) {
        store.computeIfAbsent(record.instanceId(), k -> new CopyOnWriteArrayList<>())
             .add(record);
    }

    @Override
    public List<UsageRecord> findByInstanceId(String instanceId) {
        CopyOnWriteArrayList<UsageRecord> records = store.get(instanceId);
        if (records == null) {
            return List.of();
        }
        return records.stream().collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<UsageRecord> findByInstanceIdAndTimeRange(String instanceId, long startTimestamp, long endTimestamp) {
        CopyOnWriteArrayList<UsageRecord> records = store.get(instanceId);
        if (records == null) {
            return List.of();
        }
        return records.stream()
                .filter(r -> r.startTimestamp() >= startTimestamp && r.endTimestamp() <= endTimestamp)
                .collect(Collectors.toUnmodifiableList());
    }

    @Override
    public List<UsageRecord> findByAccountId(String accountId) {
        return store.values().stream()
                .flatMap(CopyOnWriteArrayList::stream)
                .filter(r -> accountId.equals(r.accountId()))
                .collect(Collectors.toUnmodifiableList());
    }
}

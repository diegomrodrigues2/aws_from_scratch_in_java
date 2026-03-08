package com.mycloud.storage.async.changelog;

import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.repository.ChangeLogRepository;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;

public final class ChangeLog {

    private final ChangeLogRepository repository;
    private final CopyOnWriteArrayList<ChangeLogConsumer> consumers = new CopyOnWriteArrayList<>();

    public ChangeLog(ChangeLogRepository repository) {
        this.repository = Objects.requireNonNull(repository, "repository must not be null");
    }

    public void publish(ChangeLogEntry entry) {
        repository.append(entry);
        notifyConsumers(List.of(entry));
    }

    public List<ChangeLogEntry> consume(String consumerId, String shardId, long afterPosition, int limit) {
        List<ChangeLogEntry> entries = repository.readAfter(shardId, afterPosition, limit);
        if (!entries.isEmpty()) {
            repository.checkpoint(consumerId, shardId, entries.get(entries.size() - 1).sequenceNumber());
        }
        return entries;
    }

    public void checkpoint(String consumerId, String shardId, long position) {
        repository.checkpoint(consumerId, shardId, position);
    }

    public long getCheckpoint(String consumerId, String shardId) {
        return repository.getCheckpoint(consumerId, shardId);
    }

    public void expireBefore(String shardId, long beforeTimestamp) {
        repository.expireBefore(shardId, beforeTimestamp);
    }

    public void registerConsumer(ChangeLogConsumer consumer) {
        consumers.add(Objects.requireNonNull(consumer, "consumer must not be null"));
    }

    private void notifyConsumers(List<ChangeLogEntry> entries) {
        for (ChangeLogConsumer consumer : consumers) {
            try {
                consumer.onEntries(entries);
            } catch (RuntimeException ignored) {
                // Async consumers are intentionally isolated from the synchronous write path.
            }
        }
    }
}

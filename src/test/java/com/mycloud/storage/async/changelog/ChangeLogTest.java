package com.mycloud.storage.async.changelog;

import com.mycloud.storage.model.ChangeLogEntry;
import com.mycloud.storage.model.enums.OperationType;
import com.mycloud.storage.repository.inmemory.InMemoryChangeLogRepository;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ChangeLogTest {

    @Test
    void publishesConsumesCheckpointsAndExpiresEntries() {
        ChangeLog changeLog = new ChangeLog(new InMemoryChangeLogRepository(1_000L));
        AtomicInteger consumerInvocations = new AtomicInteger();
        changeLog.registerConsumer(new ChangeLogConsumer() {
            @Override
            public void onEntries(List<ChangeLogEntry> entries) {
                consumerInvocations.incrementAndGet();
            }

            @Override
            public String getConsumerId() {
                return "observer";
            }
        });
        changeLog.registerConsumer(new ChangeLogConsumer() {
            @Override
            public void onEntries(List<ChangeLogEntry> entries) {
                throw new IllegalStateException("ignored");
            }

            @Override
            public String getConsumerId() {
                return "failing-observer";
            }
        });

        changeLog.publish(new ChangeLogEntry("1", "bucket", "a.txt", "v1", OperationType.PUT, "m1", "sa-east-1", System.currentTimeMillis(), "shard-1", 1L));
        changeLog.publish(new ChangeLogEntry("2", "bucket", "b.txt", "v2", OperationType.PUT, "m2", "sa-east-1", System.currentTimeMillis(), "shard-1", 2L));

        List<ChangeLogEntry> consumed = changeLog.consume("consumer-a", "shard-1", 0L, 10);
        changeLog.expireBefore("shard-1", System.currentTimeMillis() + 1);

        assertEquals(2, consumed.size());
        assertEquals(2L, changeLog.getCheckpoint("consumer-a", "shard-1"));
        assertTrue(changeLog.consume("consumer-b", "shard-1", 0L, 10).isEmpty());
        assertEquals(2, consumerInvocations.get());
    }
}

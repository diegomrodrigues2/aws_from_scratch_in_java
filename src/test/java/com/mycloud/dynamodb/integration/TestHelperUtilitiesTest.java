package com.mycloud.dynamodb.integration;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for test helper utilities.
 * 
 * <p>Validates that StreamConsumerHelper, ThrottleDriver, ConcurrentTestDriver,
 * and PartitionKeyGenerator are correctly implemented and functional.
 */
class TestHelperUtilitiesTest {

    @Test
    void throttleResult_calculatesCorrectly() {
        ThrottleResult result = new ThrottleResult(80, 20, Duration.ofSeconds(10));
        
        assertEquals(80, result.successCount());
        assertEquals(20, result.throttledCount());
        assertEquals(100, result.totalRequests());
        assertEquals(20.0, result.throttleRate(), 0.01);
    }

    @Test
    void throttleResult_handlesZeroRequests() {
        ThrottleResult result = new ThrottleResult(0, 0, Duration.ofSeconds(1));
        
        assertEquals(0, result.totalRequests());
        assertEquals(0.0, result.throttleRate(), 0.01);
    }

    @Test
    void concurrentResult_calculatesCorrectly() {
        ConcurrentResult result = new ConcurrentResult(95, 5, List.of(
            new RuntimeException("error1"),
            new RuntimeException("error2")
        ));
        
        assertEquals(95, result.successCount());
        assertEquals(5, result.failureCount());
        assertEquals(100, result.totalExecutions());
        assertFalse(result.allSucceeded());
        assertEquals(2, result.exceptions().size());
    }

    @Test
    void concurrentResult_allSucceeded() {
        ConcurrentResult result = new ConcurrentResult(100, 0, List.of());
        
        assertTrue(result.allSucceeded());
        assertEquals("Success: 100, Failures: 0, Exceptions: 0", result.summary());
    }

    @Test
    void concurrentTestDriver_executesTasksConcurrently() {
        ConcurrentTestDriver driver = new ConcurrentTestDriver();
        AtomicInteger counter = new AtomicInteger(0);
        
        ConcurrentResult result = driver.run(
            10,  // 10 threads
            5,   // 5 iterations each
            () -> counter::incrementAndGet
        );
        
        assertEquals(50, result.successCount());
        assertEquals(0, result.failureCount());
        assertEquals(50, counter.get());
        assertTrue(result.allSucceeded());
    }

    @Test
    void concurrentTestDriver_capturesExceptions() {
        ConcurrentTestDriver driver = new ConcurrentTestDriver();
        
        ConcurrentResult result = driver.run(
            5,   // 5 threads
            2,   // 2 iterations each
            () -> () -> {
                throw new RuntimeException("Test exception");
            }
        );
        
        assertEquals(0, result.successCount());
        assertEquals(10, result.failureCount());
        assertEquals(10, result.exceptions().size());
        assertFalse(result.allSucceeded());
    }

    @Test
    void partitionKeyGenerator_samePartition_generatesKeysWithSamePrefix() {
        PartitionKeyGenerator generator = new PartitionKeyGenerator();
        
        List<String> keys = generator.samePartition(10);
        
        assertEquals(10, keys.size());
        
        // All keys should start with the same prefix (up to the UUID part)
        String firstKeyPrefix = keys.get(0).substring(0, keys.get(0).lastIndexOf('-'));
        for (String key : keys) {
            assertTrue(key.startsWith("same-pk-"));
            String keyPrefix = key.substring(0, key.lastIndexOf('-'));
            assertEquals(firstKeyPrefix, keyPrefix);
        }
    }

    @Test
    void partitionKeyGenerator_distributed_generatesUniqueKeys() {
        PartitionKeyGenerator generator = new PartitionKeyGenerator();
        
        List<String> keys = generator.distributed(20);
        
        assertEquals(20, keys.size());
        
        // All keys should be unique
        long uniqueCount = keys.stream().distinct().count();
        assertEquals(20, uniqueCount);
        
        // All keys should start with "distributed-"
        for (String key : keys) {
            assertTrue(key.startsWith("distributed-"));
        }
    }

    @Test
    void partitionKeyGenerator_hotPartition_generatesCorrectDistribution() {
        PartitionKeyGenerator generator = new PartitionKeyGenerator();
        
        List<String> keys = generator.hotPartition(100, 0.7);
        
        assertEquals(100, keys.size());
        
        // Count hot vs cold keys
        long hotCount = keys.stream().filter(k -> k.startsWith("hot-pk-")).count();
        long coldCount = keys.stream().filter(k -> k.startsWith("cold-")).count();
        
        assertEquals(70, hotCount);
        assertEquals(30, coldCount);
    }

    @Test
    void partitionKeyGenerator_computeHash_returnsConsistentHash() {
        String key = "test-partition-key";
        
        String hash1 = PartitionKeyGenerator.computeHash(key);
        String hash2 = PartitionKeyGenerator.computeHash(key);
        
        assertEquals(hash1, hash2);
        assertEquals(32, hash1.length()); // MD5 produces 32 hex characters
    }

    @Test
    void partitionKeyGenerator_computeHash_differentKeysProduceDifferentHashes() {
        String hash1 = PartitionKeyGenerator.computeHash("key1");
        String hash2 = PartitionKeyGenerator.computeHash("key2");
        
        assertNotEquals(hash1, hash2);
    }
}

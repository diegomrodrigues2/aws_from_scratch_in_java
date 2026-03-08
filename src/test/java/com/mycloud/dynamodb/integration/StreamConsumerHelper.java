package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.model.EventType;
import com.mycloud.dynamodb.model.StreamRecord;
import com.mycloud.dynamodb.stream.GetRecordsResult;
import com.mycloud.dynamodb.stream.IteratorType;
import com.mycloud.dynamodb.stream.ShardIterator;
import com.mycloud.dynamodb.stream.StreamDescription;
import com.mycloud.dynamodb.stream.StreamManager;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Helper utility for consuming DynamoDB Streams records in tests.
 * 
 * <p>Wraps GetShardIterator + GetRecords polling to simplify stream consumption
 * in test scenarios. Polls until expected records are received or timeout elapses.
 * 
 * <p>Requirements: 9.2
 */
public class StreamConsumerHelper {

    private final StreamManager streamManager;
    private static final int POLL_INTERVAL_MS = 100;
    private static final int MAX_RECORDS_PER_POLL = 100;

    public StreamConsumerHelper(StreamManager streamManager) {
        this.streamManager = streamManager;
    }

    /**
     * Polls stream until expectedCount records are received or timeout elapses.
     * 
     * @param streamArn the stream ARN (streamId)
     * @param expectedCount number of records to wait for
     * @param timeout maximum time to wait
     * @return list of consumed stream records
     * @throws RuntimeException if timeout is reached before expectedCount records received
     */
    public List<StreamRecord> consume(String streamArn, int expectedCount, Duration timeout) {
        long startTime = System.currentTimeMillis();
        long timeoutMs = timeout.toMillis();
        
        List<StreamRecord> allRecords = new ArrayList<>();
        
        // Get stream description to find shards
        StreamDescription description = streamManager.describeStream(streamArn);
        if (description.getShards().isEmpty()) {
            throw new RuntimeException("No shards found for stream: " + streamArn);
        }
        
        // For simplicity, consume from the first shard (tests typically use single partition)
        String shardId = description.getShards().get(0).getShardId();
        ShardIterator iterator = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        
        while (allRecords.size() < expectedCount) {
            long elapsed = System.currentTimeMillis() - startTime;
            if (elapsed > timeoutMs) {
                throw new RuntimeException(
                    String.format("Timeout waiting for stream records. Expected: %d, Received: %d, Timeout: %dms",
                        expectedCount, allRecords.size(), timeoutMs)
                );
            }
            
            // Poll for records
            GetRecordsResult result = streamManager.getRecords(iterator, MAX_RECORDS_PER_POLL);
            List<StreamRecord> records = result.getRecords();
            
            if (!records.isEmpty()) {
                allRecords.addAll(records);
            }
            
            // Update iterator for next poll
            iterator = result.getNextShardIterator();
            
            // If we haven't received enough records yet, wait before polling again
            if (allRecords.size() < expectedCount) {
                try {
                    Thread.sleep(POLL_INTERVAL_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    throw new RuntimeException("Interrupted while waiting for stream records", e);
                }
            }
        }
        
        return allRecords;
    }

    /**
     * Returns records filtered by eventType, polling until timeout.
     * 
     * <p>Polls the stream and collects all records of the specified type until
     * the timeout elapses. Unlike consume(), this does not require an exact count
     * and will return all matching records found within the timeout period.
     * 
     * @param streamArn the stream ARN (streamId)
     * @param type the event type to filter by (INSERT, MODIFY, REMOVE)
     * @param timeout maximum time to poll
     * @return list of stream records matching the event type
     */
    public List<StreamRecord> consumeByType(String streamArn, EventType type, Duration timeout) {
        long startTime = System.currentTimeMillis();
        long timeoutMs = timeout.toMillis();
        
        List<StreamRecord> matchingRecords = new ArrayList<>();
        
        // Get stream description to find shards
        StreamDescription description = streamManager.describeStream(streamArn);
        if (description.getShards().isEmpty()) {
            throw new RuntimeException("No shards found for stream: " + streamArn);
        }
        
        // Consume from the first shard
        String shardId = description.getShards().get(0).getShardId();
        ShardIterator iterator = streamManager.getShardIterator(shardId, IteratorType.TRIM_HORIZON);
        
        // Poll until timeout
        while (System.currentTimeMillis() - startTime < timeoutMs) {
            GetRecordsResult result = streamManager.getRecords(iterator, MAX_RECORDS_PER_POLL);
            List<StreamRecord> records = result.getRecords();
            
            // Filter by event type
            List<StreamRecord> filtered = records.stream()
                .filter(r -> r.getEventType() == type)
                .collect(Collectors.toList());
            
            matchingRecords.addAll(filtered);
            
            // Update iterator
            iterator = result.getNextShardIterator();
            
            // Short sleep between polls
            try {
                Thread.sleep(POLL_INTERVAL_MS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                break;
            }
        }
        
        return matchingRecords;
    }
}

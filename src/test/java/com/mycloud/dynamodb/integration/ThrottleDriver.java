package com.mycloud.dynamodb.integration;

import com.mycloud.dynamodb.api.DynamoDBClient;
import com.mycloud.dynamodb.model.AttributeType;
import com.mycloud.dynamodb.model.AttributeValue;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Driver for testing Global Admission Control (GAC) throttling behavior.
 * 
 * <p>Submits write requests at a controlled rate to trigger throttling when
 * provisioned throughput is exceeded. Tracks success and throttle counts.
 * 
 * <p>Requirements: 11.1
 */
public class ThrottleDriver {

    private static final String THROTTLE_EXCEPTION = "ProvisionedThroughputExceededException";

    /**
     * Submits writes at requestsPerSecond rate for durationSeconds.
     * 
     * <p>Returns counts of successful writes and throttled requests. Each write
     * is a PutItem operation with a unique partition key to avoid contention.
     * 
     * @param client the DynamoDB client
     * @param tableName the target table name
     * @param requestsPerSecond target request rate
     * @param durationSeconds how long to sustain the load
     * @return result containing success and throttle counts
     */
    public ThrottleResult drive(DynamoDBClient client, String tableName,
                                 int requestsPerSecond, int durationSeconds) {
        if (requestsPerSecond <= 0) {
            throw new IllegalArgumentException("requestsPerSecond must be positive");
        }
        if (durationSeconds <= 0) {
            throw new IllegalArgumentException("durationSeconds must be positive");
        }

        long startTime = System.currentTimeMillis();
        long durationMs = durationSeconds * 1000L;
        long intervalMs = 1000L / requestsPerSecond;
        
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger throttledCount = new AtomicInteger(0);
        
        int requestNumber = 0;
        
        while (System.currentTimeMillis() - startTime < durationMs) {
            long requestStartTime = System.currentTimeMillis();
            
            // Generate unique item
            String partitionKey = "throttle-test-" + UUID.randomUUID();
            Map<String, AttributeValue> item = new HashMap<>();
            item.put("pk", new AttributeValue(AttributeType.STRING, partitionKey));
            item.put("requestNumber", new AttributeValue(AttributeType.NUMBER, String.valueOf(requestNumber++)));
            item.put("timestamp", new AttributeValue(AttributeType.NUMBER, String.valueOf(System.currentTimeMillis())));
            
            // Submit write
            try {
                client.putItem(tableName, partitionKey, item);
                successCount.incrementAndGet();
            } catch (Exception e) {
                // Check if it's a throttle exception
                if (e.getMessage() != null && e.getMessage().contains(THROTTLE_EXCEPTION)) {
                    throttledCount.incrementAndGet();
                } else {
                    // Unexpected error - rethrow
                    throw new RuntimeException("Unexpected error during throttle test: " + e.getMessage(), e);
                }
            }
            
            // Rate limiting: sleep to maintain target rate
            long requestDuration = System.currentTimeMillis() - requestStartTime;
            long sleepTime = intervalMs - requestDuration;
            
            if (sleepTime > 0) {
                try {
                    Thread.sleep(sleepTime);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        }
        
        Duration elapsed = Duration.ofMillis(System.currentTimeMillis() - startTime);
        
        return new ThrottleResult(
            successCount.get(),
            throttledCount.get(),
            elapsed
        );
    }
}

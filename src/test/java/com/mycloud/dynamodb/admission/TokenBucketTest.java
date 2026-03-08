package com.mycloud.dynamodb.admission;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for TokenBucket.
 * Validates: Requirements 8.1, 8.3, 8.4
 */
class TokenBucketTest {

    @Test
    void newBucket_startsFullAtBurstCapacity() {
        TokenBucket bucket = new TokenBucket(10.0);
        // burst window = 300s → max = 10 * 300 = 3000
        assertEquals(3000.0, bucket.availableTokens(), 0.001);
    }

    @Test
    void tryConsume_succeeds_whenTokensAvailable() {
        TokenBucket bucket = new TokenBucket(10.0);
        assertTrue(bucket.tryConsume(100));
    }

    @Test
    void tryConsume_fails_whenInsufficientTokens() {
        TokenBucket bucket = new TokenBucket(10.0);
        // drain the entire bucket
        assertTrue(bucket.tryConsume(3000.0));
        // now there are no tokens left
        assertFalse(bucket.tryConsume(1));
    }

    @Test
    void tryConsume_deductsCorrectAmount() {
        TokenBucket bucket = new TokenBucket(10.0);
        double before = bucket.availableTokens();
        bucket.tryConsume(500);
        assertEquals(before - 500, bucket.availableTokens(), 0.001);
    }

    @Test
    void refill_addsTokens() {
        TokenBucket bucket = new TokenBucket(10.0);
        bucket.tryConsume(1000); // drain partially
        double afterDrain = bucket.availableTokens();
        bucket.refill(100);
        assertEquals(afterDrain + 100, bucket.availableTokens(), 0.001);
    }

    @Test
    void refill_cappedAtMaxTokens() {
        TokenBucket bucket = new TokenBucket(10.0);
        // bucket is already full (3000 tokens)
        bucket.refill(500);
        assertEquals(3000.0, bucket.availableTokens(), 0.001);
    }

    @Test
    void burstCapacity_accumulatesUpTo300Seconds() {
        // rate=10, default burstWindow=300 → max = 3000
        TokenBucket bucket = new TokenBucket(10.0);
        assertEquals(3000.0, bucket.availableTokens(), 0.001);
    }

    @Test
    void customBurstWindow_limitsAccumulation() {
        // rate=10, burstWindow=60 → max = 600
        TokenBucket bucket = new TokenBucket(10.0, 60);
        assertEquals(600.0, bucket.availableTokens(), 0.001);
    }

    @Test
    void refillBasedOnTime_addsTokensProportionalToElapsedTime() {
        TokenBucket bucket = new TokenBucket(10.0);
        // drain completely
        bucket.tryConsume(3000.0);
        assertEquals(0.0, bucket.availableTokens(), 0.001);

        long now = System.currentTimeMillis();
        // simulate 1000ms elapsed → should add 10 tokens (rate=10/s)
        bucket.refillBasedOnTime(now + 1000);
        assertEquals(10.0, bucket.availableTokens(), 0.1);
    }

    @Test
    void refillBasedOnTime_doesNotExceedMax() {
        TokenBucket bucket = new TokenBucket(10.0);
        // bucket is full; refilling based on time should not exceed max
        long now = System.currentTimeMillis();
        bucket.refillBasedOnTime(now + 5000);
        assertEquals(3000.0, bucket.availableTokens(), 0.001);
    }

    @Test
    void tryConsume_fractionalTokens() {
        TokenBucket bucket = new TokenBucket(10.0);
        // consume 0.5 tokens (eventual read cost)
        assertTrue(bucket.tryConsume(0.5));
        assertEquals(2999.5, bucket.availableTokens(), 0.001);
    }
}

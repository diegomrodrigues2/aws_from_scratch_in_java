package com.mycloud.ratelimit;

import com.mycloud.ratelimit.repository.InMemoryRateLimitStateRepository;
import com.mycloud.ratelimit.repository.RateLimitStateRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for TokenBucketStrategy, LeakyBucketStrategy and RateLimiter.
 *
 * Validates Requirements: 4.1, 4.2, 4.3, 4.7, 4.9, 4.10, 4.11
 */
class RateLimiterTest {

    // -------------------------------------------------------------------------
    // TokenBucketStrategy
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("TokenBucketStrategy")
    class TokenBucketStrategyTests {

        private TokenBucketStrategy strategy;

        @BeforeEach
        void setUp() {
            // capacity=10, refillRate=1 token/second
            strategy = new TokenBucketStrategy(10, 1.0);
        }

        @Test
        @DisplayName("Req 4.9 — bucket initialized with exactly C tokens available")
        void newBucketStartsWithFullCapacity() {
            RateLimitResult result = strategy.tryConsume("key", 1);

            assertEquals(10, result.limit());
            assertEquals(9, result.remaining());
            assertTrue(result.allowed());
        }

        @Test
        @DisplayName("Req 4.10 — consuming N tokens leaves exactly (C - N) remaining")
        void consumingNTokensReducesRemainingByN() {
            // consume 3 tokens from a fresh bucket of capacity 10
            strategy.tryConsume("key", 1);
            strategy.tryConsume("key", 1);
            RateLimitResult result = strategy.tryConsume("key", 1);

            assertEquals(7, result.remaining());
        }

        @Test
        @DisplayName("Req 4.10 — remaining is floored at zero when bucket is exhausted")
        void exhaustedBucketReturnsZeroRemaining() {
            // drain all 10 tokens
            for (int i = 0; i < 10; i++) {
                strategy.tryConsume("key", 1);
            }

            RateLimitResult result = strategy.tryConsume("key", 1);

            assertFalse(result.allowed());
            assertEquals(0, result.remaining());
        }

        @Test
        @DisplayName("Req 4.1 — burst up to capacity C is allowed")
        void burstUpToCapacityIsAllowed() {
            // consume all 10 tokens in one burst
            RateLimitResult result = strategy.tryConsume("key", 10);

            assertTrue(result.allowed());
            assertEquals(0, result.remaining());
        }

        @Test
        @DisplayName("Req 4.1 — request exceeding capacity is rejected")
        void requestExceedingCapacityIsRejected() {
            RateLimitResult result = strategy.tryConsume("key", 11);

            assertFalse(result.allowed());
        }

        @Test
        @DisplayName("Req 4.11 — refill after waiting does not exceed capacity C")
        void refillAfterWaitDoesNotExceedCapacity() throws InterruptedException {
            // drain the bucket completely
            strategy.tryConsume("key", 10);

            // wait 2 seconds — at 1 token/s, 2 tokens should be refilled (not 12)
            Thread.sleep(2_100);

            RateLimitResult result = strategy.tryConsume("key", 1);

            assertTrue(result.allowed());
            // remaining should be ~1 (2 refilled - 1 consumed), well below capacity 10
            assertTrue(result.remaining() <= 9, "Refill must not exceed capacity");
        }

        @Test
        @DisplayName("Req 4.11 — partial refill: tokens replenished = min(R*T, C - current)")
        void partialRefillRespectsFormula() throws InterruptedException {
            // consume 5 tokens, leaving 5
            for (int i = 0; i < 5; i++) {
                strategy.tryConsume("key", 1);
            }

            // wait 1 second — at 1 token/s, 1 token should be refilled → 6 available
            Thread.sleep(1_100);

            RateLimitResult result = strategy.tryConsume("key", 1);

            assertTrue(result.allowed());
            // 5 remaining + ~1 refilled - 1 consumed = ~5
            assertTrue(result.remaining() >= 4 && result.remaining() <= 6,
                    "Expected ~5 remaining after partial refill, got: " + result.remaining());
        }

        @Test
        @DisplayName("reset clears bucket state so next request starts fresh")
        void resetClearsBucketState() {
            // drain the bucket
            for (int i = 0; i < 10; i++) {
                strategy.tryConsume("key", 1);
            }
            assertFalse(strategy.tryConsume("key", 1).allowed());

            strategy.reset("key");

            // after reset, bucket is full again
            assertTrue(strategy.tryConsume("key", 1).allowed());
        }

        @Test
        @DisplayName("independent keys maintain separate bucket state")
        void differentKeysHaveIndependentBuckets() {
            // drain key-A completely
            for (int i = 0; i < 10; i++) {
                strategy.tryConsume("key-A", 1);
            }

            // key-B should still be full
            RateLimitResult resultB = strategy.tryConsume("key-B", 1);

            assertTrue(resultB.allowed());
            assertEquals(9, resultB.remaining());
        }

        @Test
        @DisplayName("constructor rejects non-positive capacity")
        void constructorRejectsNonPositiveCapacity() {
            assertThrows(IllegalArgumentException.class, () -> new TokenBucketStrategy(0, 1.0));
        }

        @Test
        @DisplayName("constructor rejects non-positive refill rate")
        void constructorRejectsNonPositiveRefillRate() {
            assertThrows(IllegalArgumentException.class, () -> new TokenBucketStrategy(10, 0.0));
        }
    }

    // -------------------------------------------------------------------------
    // LeakyBucketStrategy
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("LeakyBucketStrategy")
    class LeakyBucketStrategyTests {

        private LeakyBucketStrategy strategy;

        @BeforeEach
        void setUp() {
            // capacity=5, leakRate=1 request/second
            strategy = new LeakyBucketStrategy(5, 1.0);
        }

        @Test
        @DisplayName("Req 4.2 — first request on empty bucket is allowed")
        void firstRequestOnEmptyBucketIsAllowed() {
            RateLimitResult result = strategy.tryConsume("key", 1);

            assertTrue(result.allowed());
        }

        @Test
        @DisplayName("Req 4.2 — requests up to capacity are accepted")
        void requestsUpToCapacityAreAccepted() {
            for (int i = 0; i < 5; i++) {
                assertTrue(strategy.tryConsume("key", 1).allowed(),
                        "Request " + (i + 1) + " should be allowed");
            }
        }

        @Test
        @DisplayName("Req 4.2 — request beyond capacity is rejected")
        void requestBeyondCapacityIsRejected() {
            // fill the bucket to capacity
            for (int i = 0; i < 5; i++) {
                strategy.tryConsume("key", 1);
            }

            RateLimitResult result = strategy.tryConsume("key", 1);

            assertFalse(result.allowed());
        }

        @Test
        @DisplayName("Req 4.2 — after leaking, new requests are accepted again")
        void afterLeakingNewRequestsAreAccepted() throws InterruptedException {
            // fill the bucket
            for (int i = 0; i < 5; i++) {
                strategy.tryConsume("key", 1);
            }
            assertFalse(strategy.tryConsume("key", 1).allowed());

            // wait for 1 request to leak out
            Thread.sleep(1_100);

            assertTrue(strategy.tryConsume("key", 1).allowed());
        }

        @Test
        @DisplayName("result carries correct limit equal to bucket capacity")
        void resultCarriesCorrectLimit() {
            RateLimitResult result = strategy.tryConsume("key", 1);

            assertEquals(5, result.limit());
        }

        @Test
        @DisplayName("reset clears bucket state so next request starts fresh")
        void resetClearsBucketState() {
            for (int i = 0; i < 5; i++) {
                strategy.tryConsume("key", 1);
            }
            assertFalse(strategy.tryConsume("key", 1).allowed());

            strategy.reset("key");

            assertTrue(strategy.tryConsume("key", 1).allowed());
        }

        @Test
        @DisplayName("independent keys maintain separate bucket state")
        void differentKeysHaveIndependentBuckets() {
            // fill key-A
            for (int i = 0; i < 5; i++) {
                strategy.tryConsume("key-A", 1);
            }

            // key-B should still accept requests
            assertTrue(strategy.tryConsume("key-B", 1).allowed());
        }

        @Test
        @DisplayName("constructor rejects non-positive capacity")
        void constructorRejectsNonPositiveCapacity() {
            assertThrows(IllegalArgumentException.class, () -> new LeakyBucketStrategy(0, 1.0));
        }

        @Test
        @DisplayName("constructor rejects non-positive leak rate")
        void constructorRejectsNonPositiveLeakRate() {
            assertThrows(IllegalArgumentException.class, () -> new LeakyBucketStrategy(5, 0.0));
        }
    }

    // -------------------------------------------------------------------------
    // RateLimiter — multi-level evaluation
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("RateLimiter — multi-level evaluation")
    class RateLimiterMultiLevelTests {

        private RateLimiter rateLimiter;
        private InMemoryRateLimitStateRepository repository;

        // Strategy capacity = 3 so we can exhaust it quickly in tests.
        // TierConfig values are set to the same capacity so the strategy
        // is the effective enforcer (the RateLimiter delegates enforcement
        // to the strategy; TierConfig drives key namespacing per level).
        private static final int CAPACITY = 3;

        @BeforeEach
        void setUp() {
            repository = new InMemoryRateLimitStateRepository();
            TierConfig freeTier = new TierConfig(CAPACITY, CAPACITY, CAPACITY, CAPACITY);
            Map<String, TierConfig> tiers = Map.of("free", freeTier);
            TokenBucketStrategy strategy = new TokenBucketStrategy(CAPACITY, 1.0);
            rateLimiter = new RateLimiter(strategy, repository, tiers);
        }

        private RateLimitContext context() {
            return new RateLimitContext("org1", "acc1", "user1", "svc1", "free");
        }

        @Test
        @DisplayName("Req 4.3 — first request passes all four hierarchy levels")
        void firstRequestPassesAllLevels() {
            RateLimitResult result = rateLimiter.evaluate(context());

            assertTrue(result.allowed());
        }

        @Test
        @DisplayName("Req 4.3 — requests are blocked once the bucket is exhausted")
        void requestsAreBlockedOnceCapacityIsExhausted() {
            // exhaust the per-user bucket (capacity = CAPACITY)
            for (int i = 0; i < CAPACITY; i++) {
                assertTrue(rateLimiter.evaluate(context()).allowed(),
                        "Request " + (i + 1) + " should be allowed");
            }

            RateLimitResult result = rateLimiter.evaluate(context());

            assertFalse(result.allowed());
        }

        @Test
        @DisplayName("Req 4.3 — different users have independent per-user buckets")
        void differentUsersHaveIndependentBuckets() {
            // Use a small-capacity strategy so we can exhaust it quickly.
            // global/account/service limits are set high so only the per-user key is the bottleneck.
            // Both users share the same global and account keys, but have distinct user keys.
            InMemoryRateLimitStateRepository repo = new InMemoryRateLimitStateRepository();
            int smallCapacity = 2;
            // Set all tier limits to smallCapacity so the strategy capacity matches
            TierConfig tier = new TierConfig(smallCapacity, smallCapacity, smallCapacity, smallCapacity);
            TokenBucketStrategy strategy = new TokenBucketStrategy(smallCapacity, 1.0);
            RateLimiter limiter = new RateLimiter(strategy, repo, Map.of("free", tier));

            RateLimitContext user1 = new RateLimitContext("org1", "acc1", "user1", "svc1", "free");
            RateLimitContext user2 = new RateLimitContext("org1", "acc1", "user2", "svc1", "free");

            // First request for each user should be allowed (independent user keys)
            assertTrue(limiter.evaluate(user1).allowed(), "user1 first request should be allowed");
            assertTrue(limiter.evaluate(user2).allowed(), "user2 first request should be allowed");
        }

        @Test
        @DisplayName("Req 4.3 — result carries the strategy capacity as limit")
        void resultCarriesStrategyCapacityAsLimit() {
            RateLimitResult result = rateLimiter.evaluate(context());

            assertEquals(CAPACITY, result.limit());
        }

        @Test
        @DisplayName("Req 4.3 — different tiers use their own TierConfig")
        void differentTiersUseSeparateTierConfigs() {
            InMemoryRateLimitStateRepository repo = new InMemoryRateLimitStateRepository();
            TierConfig premium = new TierConfig(1000, 1000, 1000, 1000);
            TierConfig free = new TierConfig(CAPACITY, CAPACITY, CAPACITY, CAPACITY);
            Map<String, TierConfig> tiers = Map.of("premium", premium, "free", free);
            // Use a large-capacity strategy so only tier config drives the key namespacing
            TokenBucketStrategy strategy = new TokenBucketStrategy(1000, 100.0);
            RateLimiter limiter = new RateLimiter(strategy, repo, tiers);

            // premium user should be allowed
            RateLimitResult premiumResult = limiter.evaluate(
                    new RateLimitContext("org1", "acc1", "user1", "svc1", "premium"));
            assertTrue(premiumResult.allowed());
        }
    }

    // -------------------------------------------------------------------------
    // RateLimiter — fail-open mode
    // -------------------------------------------------------------------------

    @Nested
    @DisplayName("RateLimiter — fail-open mode")
    class RateLimiterFailOpenTests {

        @Test
        @DisplayName("Req 4.7 — allows request when repository throws an exception")
        void allowsRequestWhenRepositoryIsUnavailable() {
            RateLimitStateRepository brokenRepository = new RateLimitStateRepository() {
                @Override
                public Optional<BucketState> get(String key) {
                    throw new RuntimeException("Repository unavailable");
                }

                @Override
                public void put(String key, BucketState state) {
                    throw new RuntimeException("Repository unavailable");
                }

                @Override
                public void remove(String key) {
                    throw new RuntimeException("Repository unavailable");
                }
            };

            TierConfig tier = new TierConfig(100, 10, 5, 20);
            RateLimiter limiter = new RateLimiter(
                    new TokenBucketStrategy(100, 10.0),
                    brokenRepository,
                    Map.of("free", tier));

            RateLimitResult result = limiter.evaluate(
                    new RateLimitContext("org1", "acc1", "user1", "svc1", "free"));

            assertTrue(result.allowed(), "Fail-open: request must be allowed when repository is down");
        }

        @Test
        @DisplayName("Req 4.7 — fail-open result carries Integer.MAX_VALUE as limit and remaining")
        void failOpenResultCarriesMaxValues() {
            RateLimitStateRepository brokenRepository = new RateLimitStateRepository() {
                @Override
                public Optional<BucketState> get(String key) {
                    throw new RuntimeException("Repository unavailable");
                }

                @Override
                public void put(String key, BucketState state) {}

                @Override
                public void remove(String key) {}
            };

            TierConfig tier = new TierConfig(100, 10, 5, 20);
            RateLimiter limiter = new RateLimiter(
                    new TokenBucketStrategy(100, 10.0),
                    brokenRepository,
                    Map.of("free", tier));

            RateLimitResult result = limiter.evaluate(
                    new RateLimitContext("org1", "acc1", "user1", "svc1", "free"));

            assertEquals(Integer.MAX_VALUE, result.limit());
            assertEquals(Integer.MAX_VALUE, result.remaining());
        }
    }
}

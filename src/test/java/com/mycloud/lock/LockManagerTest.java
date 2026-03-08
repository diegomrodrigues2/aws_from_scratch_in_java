package com.mycloud.lock;

import com.mycloud.lock.repository.InMemoryLockRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Unit tests for {@link LockManager}.
 *
 * <p>Validates Requirements: 6.1, 6.2, 6.3, 6.4, 6.5, 6.6, 6.7, 6.8
 */
class LockManagerTest {

    private static final String KEY   = "resource/key-1";
    private static final String ALICE = "holder-alice";
    private static final String BOB   = "holder-bob";
    private static final long   TTL   = 5_000; // 5 s — long enough for normal tests

    private LockManager lockManager;

    @BeforeEach
    void setUp() {
        lockManager = new LockManager(new InMemoryLockRepository());
    }

    // =========================================================================
    // Acquire — basic grant and rejection (Req 6.1, 6.2, 6.7)
    // =========================================================================

    @Nested
    @DisplayName("Acquire — grant and rejection")
    class AcquireTests {

        @Test
        @DisplayName("Req 6.1 — acquire on a free key grants the lock")
        void acquireOnFreeKeyGrantsLock() {
            LockResult result = lockManager.acquire(KEY, ALICE, TTL);

            assertTrue(result.acquired());
        }

        @Test
        @DisplayName("Req 6.1 — granted result contains a non-null lease")
        void grantedResultContainsNonNullLease() {
            LockResult result = lockManager.acquire(KEY, ALICE, TTL);

            assertNotNull(result.lease());
        }

        @Test
        @DisplayName("Req 6.1 — granted lease carries a positive FencingToken")
        void grantedLeaseCarriesPositiveFencingToken() {
            LockResult result = lockManager.acquire(KEY, ALICE, TTL);

            assertTrue(result.lease().getFencingToken().getValue() > 0);
        }

        @Test
        @DisplayName("Req 6.2 — acquire on a key held by another holder is rejected")
        void acquireOnKeyHeldByAnotherIsRejected() {
            lockManager.acquire(KEY, ALICE, TTL);

            LockResult result = lockManager.acquire(KEY, BOB, TTL);

            assertFalse(result.acquired());
        }

        @Test
        @DisplayName("Req 6.2 — rejected result contains a non-null reason")
        void rejectedResultContainsNonNullReason() {
            lockManager.acquire(KEY, ALICE, TTL);

            LockResult result = lockManager.acquire(KEY, BOB, TTL);

            assertNotNull(result.reason());
        }

        @Test
        @DisplayName("Req 6.7 — acquiring key-A does not block acquiring key-B")
        void locksOnDifferentKeysAreIndependent() {
            lockManager.acquire("key-A", ALICE, TTL);

            LockResult result = lockManager.acquire("key-B", BOB, TTL);

            assertTrue(result.acquired());
        }

        @Test
        @DisplayName("same holder re-acquiring an active lock returns success")
        void sameHolderReacquiringActiveLockReturnsSuccess() {
            lockManager.acquire(KEY, ALICE, TTL);

            LockResult result = lockManager.acquire(KEY, ALICE, TTL);

            assertTrue(result.acquired());
        }

        @Test
        @DisplayName("same holder re-acquiring does not increment the FencingToken")
        void sameHolderReacquiringDoesNotIncrementToken() {
            LockResult first  = lockManager.acquire(KEY, ALICE, TTL);
            LockResult second = lockManager.acquire(KEY, ALICE, TTL);

            assertEquals(first.lease().getFencingToken(), second.lease().getFencingToken());
        }

        @Test
        @DisplayName("acquire rejects null key")
        void acquireRejectsNullKey() {
            assertThrows(NullPointerException.class,
                    () -> lockManager.acquire(null, ALICE, TTL));
        }

        @Test
        @DisplayName("acquire rejects null holderId")
        void acquireRejectsNullHolderId() {
            assertThrows(NullPointerException.class,
                    () -> lockManager.acquire(KEY, null, TTL));
        }
    }

    // =========================================================================
    // Renew (Req 6.3)
    // =========================================================================

    @Nested
    @DisplayName("Renew — lease extension")
    class RenewTests {

        @Test
        @DisplayName("Req 6.3 — renew by the holder before expiry returns true")
        void renewByHolderBeforeExpiryReturnsTrue() {
            lockManager.acquire(KEY, ALICE, TTL);

            boolean renewed = lockManager.renew(KEY, ALICE, TTL);

            assertTrue(renewed);
        }

        @Test
        @DisplayName("Req 6.3 — renew extends the lease expiry")
        void renewExtendsLeaseExpiry() {
            lockManager.acquire(KEY, ALICE, TTL);
            long expiryBefore = lockManager.acquire(KEY, ALICE, TTL).lease().getExpiresAt();

            lockManager.renew(KEY, ALICE, TTL);

            // Re-acquire same holder to read the updated lease
            long expiryAfter = lockManager.acquire(KEY, ALICE, TTL).lease().getExpiresAt();
            assertTrue(expiryAfter >= expiryBefore);
        }

        @Test
        @DisplayName("renew by a non-holder returns false")
        void renewByNonHolderReturnsFalse() {
            lockManager.acquire(KEY, ALICE, TTL);

            boolean result = lockManager.renew(KEY, BOB, TTL);

            assertFalse(result);
        }

        @Test
        @DisplayName("renew on an expired lease returns false")
        void renewOnExpiredLeaseReturnsFalse() throws InterruptedException {
            lockManager.acquire(KEY, ALICE, 50); // 50 ms lease
            Thread.sleep(100);                   // let it expire

            boolean result = lockManager.renew(KEY, ALICE, TTL);

            assertFalse(result);
        }

        @Test
        @DisplayName("renew on a key with no lease returns false")
        void renewOnKeyWithNoLeaseReturnsFalse() {
            boolean result = lockManager.renew("no-such-key", ALICE, TTL);

            assertFalse(result);
        }
    }

    // =========================================================================
    // Release (Req 6.2)
    // =========================================================================

    @Nested
    @DisplayName("Release — lock removal")
    class ReleaseTests {

        @Test
        @DisplayName("release by the holder removes the lease")
        void releaseByHolderRemovesLease() {
            lockManager.acquire(KEY, ALICE, TTL);

            boolean released = lockManager.release(KEY, ALICE);

            assertTrue(released);
        }

        @Test
        @DisplayName("after release, another holder can acquire the lock")
        void afterReleaseAnotherHolderCanAcquire() {
            lockManager.acquire(KEY, ALICE, TTL);
            lockManager.release(KEY, ALICE);

            LockResult result = lockManager.acquire(KEY, BOB, TTL);

            assertTrue(result.acquired());
        }

        @Test
        @DisplayName("release by a non-holder returns false")
        void releaseByNonHolderReturnsFalse() {
            lockManager.acquire(KEY, ALICE, TTL);

            boolean result = lockManager.release(KEY, BOB);

            assertFalse(result);
        }

        @Test
        @DisplayName("release on a key with no lease returns false")
        void releaseOnKeyWithNoLeaseReturnsFalse() {
            boolean result = lockManager.release("no-such-key", ALICE);

            assertFalse(result);
        }
    }

    // =========================================================================
    // Expiry and lazy eviction (Req 6.4, 6.8)
    // =========================================================================

    @Nested
    @DisplayName("Expiry — lazy eviction and re-grant")
    class ExpiryTests {

        @Test
        @DisplayName("Req 6.4 — after lease expires, a new holder can acquire the lock")
        void afterExpiryNewHolderCanAcquire() throws InterruptedException {
            lockManager.acquire(KEY, ALICE, 50); // 50 ms lease
            Thread.sleep(100);                   // let it expire

            LockResult result = lockManager.acquire(KEY, BOB, TTL);

            assertTrue(result.acquired());
        }

        @Test
        @DisplayName("Req 6.8 — FencingToken is incremented when a new holder acquires after expiry")
        void fencingTokenIncrementedAfterExpiry() throws InterruptedException {
            LockResult first = lockManager.acquire(KEY, ALICE, 50);
            Thread.sleep(100);

            LockResult second = lockManager.acquire(KEY, BOB, TTL);

            assertTrue(second.lease().getFencingToken().isNewerThan(first.lease().getFencingToken()));
        }
    }

    // =========================================================================
    // FencingToken monotonicity (Req 6.5)
    // =========================================================================

    @Nested
    @DisplayName("FencingToken — monotonic ordering")
    class FencingTokenMonotonicityTests {

        @Test
        @DisplayName("Req 6.5 — FencingTokens are monotonically increasing across successive grants")
        void fencingTokensAreMonotonicallyIncreasing() throws InterruptedException {
            LockResult first = lockManager.acquire(KEY, ALICE, 50);
            Thread.sleep(100);
            LockResult second = lockManager.acquire(KEY, BOB, 50);
            Thread.sleep(100);
            LockResult third = lockManager.acquire(KEY, ALICE, TTL);

            assertTrue(second.lease().getFencingToken().isNewerThan(first.lease().getFencingToken()));
            assertTrue(third.lease().getFencingToken().isNewerThan(second.lease().getFencingToken()));
        }

        @Test
        @DisplayName("Req 6.5 — tokens on different keys are also globally ordered")
        void tokensOnDifferentKeysAreGloballyOrdered() {
            LockResult resultA = lockManager.acquire("key-A", ALICE, TTL);
            LockResult resultB = lockManager.acquire("key-B", BOB, TTL);

            assertTrue(resultB.lease().getFencingToken().isNewerThan(
                    resultA.lease().getFencingToken()));
        }
    }

    // =========================================================================
    // validateFencingToken (Req 6.6)
    // =========================================================================

    @Nested
    @DisplayName("validateFencingToken — stale token rejection")
    class ValidateFencingTokenTests {

        @Test
        @DisplayName("Req 6.6 — current token is accepted (>= semantics)")
        void currentTokenIsAccepted() {
            LockResult result = lockManager.acquire(KEY, ALICE, TTL);

            boolean valid = lockManager.validateFencingToken(KEY, result.lease().getFencingToken());

            assertTrue(valid);
        }

        @Test
        @DisplayName("Req 6.6 — obsolete token (value < current) is rejected")
        void obsoleteTokenIsRejected() throws InterruptedException {
            LockResult first = lockManager.acquire(KEY, ALICE, 50);
            Thread.sleep(100);
            lockManager.acquire(KEY, BOB, TTL); // issues a newer token

            boolean valid = lockManager.validateFencingToken(KEY, first.lease().getFencingToken());

            assertFalse(valid);
        }

        @Test
        @DisplayName("Req 6.6 — token equal to current lease token is accepted (>= semantics)")
        void tokenEqualToCurrentIsAccepted() {
            LockResult result = lockManager.acquire(KEY, ALICE, TTL);
            FencingToken sameValue = new FencingToken(result.lease().getFencingToken().getValue());

            boolean valid = lockManager.validateFencingToken(KEY, sameValue);

            assertTrue(valid);
        }

        @Test
        @DisplayName("validateFencingToken returns false when no lease exists for the key")
        void validateReturnsFalseWhenNoLeaseExists() {
            boolean valid = lockManager.validateFencingToken("no-such-key", new FencingToken(1));

            assertFalse(valid);
        }
    }

    // =========================================================================
    // Constructor validation
    // =========================================================================

    @Nested
    @DisplayName("Constructor — validation")
    class ConstructorValidationTests {

        @Test
        @DisplayName("constructor rejects null repository")
        void constructorRejectsNullRepository() {
            assertThrows(NullPointerException.class, () -> new LockManager(null));
        }
    }
}

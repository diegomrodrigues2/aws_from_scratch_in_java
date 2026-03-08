package com.mycloud.dynamodb.integration;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

/**
 * Driver for multi-threaded concurrent stress tests.
 * 
 * <p>Manages thread pools and executes tasks concurrently to detect race conditions,
 * deadlocks, and data corruption under realistic concurrency.
 * 
 * <p>Requirements: 18.1, 18.2
 */
public class ConcurrentTestDriver {

    private static final long DEFAULT_TIMEOUT_SECONDS = 300; // 5 minutes

    /**
     * Runs taskFactory.get() on threadCount threads, each executing iterationsPerThread times.
     * 
     * <p>All threads start simultaneously (via CountDownLatch) to maximize contention.
     * Collects all exceptions and fails if any unexpected exception occurs.
     * 
     * @param threadCount number of concurrent threads
     * @param iterationsPerThread number of times each thread executes the task
     * @param taskFactory supplier that creates a Runnable for each thread
     * @return result containing success/failure counts and any exceptions
     * @throws RuntimeException if threads fail to complete within timeout
     */
    public ConcurrentResult run(int threadCount, int iterationsPerThread,
                                 Supplier<Runnable> taskFactory) {
        if (threadCount <= 0) {
            throw new IllegalArgumentException("threadCount must be positive");
        }
        if (iterationsPerThread <= 0) {
            throw new IllegalArgumentException("iterationsPerThread must be positive");
        }

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        CountDownLatch startLatch = new CountDownLatch(1);
        CountDownLatch completionLatch = new CountDownLatch(threadCount);
        
        AtomicInteger successCount = new AtomicInteger(0);
        AtomicInteger failureCount = new AtomicInteger(0);
        List<Throwable> exceptions = new ArrayList<>();
        
        // Submit tasks to thread pool
        for (int i = 0; i < threadCount; i++) {
            final int threadId = i;
            executor.submit(() -> {
                try {
                    // Wait for all threads to be ready
                    startLatch.await();
                    
                    // Execute iterations
                    Runnable task = taskFactory.get();
                    for (int iteration = 0; iteration < iterationsPerThread; iteration++) {
                        try {
                            task.run();
                            successCount.incrementAndGet();
                        } catch (Throwable t) {
                            failureCount.incrementAndGet();
                            synchronized (exceptions) {
                                exceptions.add(new RuntimeException(
                                    "Thread " + threadId + ", iteration " + iteration + ": " + t.getMessage(), t));
                            }
                        }
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    synchronized (exceptions) {
                        exceptions.add(new RuntimeException("Thread " + threadId + " interrupted", e));
                    }
                } finally {
                    completionLatch.countDown();
                }
            });
        }
        
        // Start all threads simultaneously
        startLatch.countDown();
        
        // Wait for completion
        try {
            boolean completed = completionLatch.await(DEFAULT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!completed) {
                throw new RuntimeException(
                    String.format("Concurrent test timed out after %d seconds. " +
                        "Completed: %d/%d threads",
                        DEFAULT_TIMEOUT_SECONDS,
                        threadCount - completionLatch.getCount(),
                        threadCount)
                );
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new RuntimeException("Interrupted while waiting for concurrent test completion", e);
        } finally {
            executor.shutdown();
            try {
                if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                    executor.shutdownNow();
                }
            } catch (InterruptedException e) {
                executor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
        
        return new ConcurrentResult(
            successCount.get(),
            failureCount.get(),
            new ArrayList<>(exceptions)
        );
    }
}

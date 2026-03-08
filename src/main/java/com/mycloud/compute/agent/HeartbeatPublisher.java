package com.mycloud.compute.agent;

import com.mycloud.discovery.ServiceRegistry;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;

/**
 * Sends periodic heartbeats to the ControlPlane via ServiceRegistry.
 * Default interval: 30 seconds (configurable).
 *
 * Requirements: 7.6
 */
public class HeartbeatPublisher {

    static final long DEFAULT_INTERVAL_SECONDS = 30L;

    private final ServiceRegistry serviceRegistry;
    private final String serviceId;
    private final String instanceId;
    private final long intervalSeconds;
    private final ScheduledExecutorService scheduler;
    private ScheduledFuture<?> heartbeatTask;

    public HeartbeatPublisher(ServiceRegistry serviceRegistry, String serviceId, String instanceId) {
        this(serviceRegistry, serviceId, instanceId, DEFAULT_INTERVAL_SECONDS);
    }

    public HeartbeatPublisher(ServiceRegistry serviceRegistry, String serviceId, String instanceId,
                               long intervalSeconds) {
        this.serviceRegistry = serviceRegistry;
        this.serviceId = serviceId;
        this.instanceId = instanceId;
        this.intervalSeconds = intervalSeconds;
        this.scheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "heartbeat-" + instanceId);
            t.setDaemon(true);
            return t;
        });
    }

    /** Starts sending periodic heartbeats. */
    public void start() {
        heartbeatTask = scheduler.scheduleAtFixedRate(
            this::sendHeartbeat,
            0L,
            intervalSeconds,
            TimeUnit.SECONDS
        );
    }

    /** Stops the heartbeat publisher and shuts down the scheduler. */
    public void stop() {
        if (heartbeatTask != null) {
            heartbeatTask.cancel(false);
        }
        scheduler.shutdown();
    }

    /** Sends a single heartbeat — also callable directly for testing. */
    void sendHeartbeat() {
        try {
            serviceRegistry.heartbeat(serviceId, instanceId);
        } catch (Exception e) {
            // Heartbeat failure is non-fatal; agent continues operating autonomously
        }
    }
}

package com.mycloud.storage.api.filter;

import com.mycloud.gateway.core.FilterChain;
import com.mycloud.gateway.core.GatewayException;
import com.mycloud.gateway.core.GatewayFilter;
import com.mycloud.gateway.core.GatewayRequest;
import com.mycloud.gateway.core.GatewayResponse;

import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

public final class StorageAdmissionFilter implements GatewayFilter {

    private static final int ORDER = 35;
    private static final int WRITE_LIMIT_PER_SECOND = 3_500;
    private static final int READ_LIMIT_PER_SECOND = 5_500;

    private final ConcurrentHashMap<String, WindowCounter> counters = new ConcurrentHashMap<>();

    @Override
    public void doFilter(GatewayRequest request, GatewayResponse response, FilterChain chain)
            throws GatewayException {
        Objects.requireNonNull(request, "request must not be null");
        Objects.requireNonNull(response, "response must not be null");
        Objects.requireNonNull(chain, "chain must not be null");

        String prefix = partitionedPrefix(request.getPath());
        long currentSecond = System.currentTimeMillis() / 1_000L;
        String counterKey = prefix + "|" + (isWriteMethod(request.getMethod()) ? "write" : "read");
        WindowCounter counter = counters.computeIfAbsent(counterKey, ignored -> new WindowCounter(currentSecond));
        counter.rollWindow(currentSecond);

        int limit = isWriteMethod(request.getMethod()) ? WRITE_LIMIT_PER_SECOND : READ_LIMIT_PER_SECOND;
        if (counter.requests.incrementAndGet() > limit) {
            response.setStatusCode(503);
            response.setBody("SlowDown");
            return;
        }
        chain.doFilter(request, response);
    }

    @Override
    public int getOrder() {
        return ORDER;
    }

    private boolean isWriteMethod(String method) {
        return "PUT".equalsIgnoreCase(method)
                || "POST".equalsIgnoreCase(method)
                || "DELETE".equalsIgnoreCase(method)
                || "COPY".equalsIgnoreCase(method);
    }

    private String partitionedPrefix(String path) {
        if (path == null || path.isBlank()) {
            return "/";
        }
        String normalized = path.startsWith("/") ? path.substring(1) : path;
        String[] segments = normalized.split("/");
        if (segments.length <= 2) {
            return normalized;
        }
        return segments[0] + "/" + segments[1];
    }

    private static final class WindowCounter {
        private volatile long second;
        private final AtomicInteger requests = new AtomicInteger();

        private WindowCounter(long second) {
            this.second = second;
        }

        private synchronized void rollWindow(long currentSecond) {
            if (second != currentSecond) {
                second = currentSecond;
                requests.set(0);
            }
        }
    }
}

package com.remote.auth.service;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.server.ResponseStatusException;

import java.time.Duration;
import java.util.HashMap;
import java.util.Map;

@Service
public class EmailRequestRateLimiter {

    private static final int MAX_REQUESTS = 10;
    private static final int MAX_TRACKED_ADDRESSES = 10000;

    private static final long WINDOW_NANOS =
            Duration.ofMinutes(10).toNanos();

    private static final long CLEANUP_INTERVAL_NANOS =
            Duration.ofMinutes(1).toNanos();

    private final Map<String, RequestWindow> windows =
            new HashMap<>();

    private long lastCleanup = System.nanoTime();

    public synchronized void check(String ipAddress) {
        long now = System.nanoTime();

        if (now - lastCleanup >= CLEANUP_INTERVAL_NANOS) {
            windows.entrySet().removeIf(
                    entry -> now - entry.getValue().startedAt()
                            >= WINDOW_NANOS
            );

            lastCleanup = now;
        }

        RequestWindow window = windows.get(ipAddress);

        if (window == null) {
            if (windows.size() >= MAX_TRACKED_ADDRESSES) {
                throw rateLimitExceeded();
            }

            windows.put(
                    ipAddress,
                    new RequestWindow(now, 1)
            );

            return;
        }

        if (now - window.startedAt() >= WINDOW_NANOS) {
            windows.put(
                    ipAddress,
                    new RequestWindow(now, 1)
            );

            return;
        }

        if (window.requests() >= MAX_REQUESTS) {
            throw rateLimitExceeded();
        }

        windows.put(
                ipAddress,
                new RequestWindow(
                        window.startedAt(),
                        window.requests() + 1
                )
        );
    }

    private ResponseStatusException rateLimitExceeded() {
        return new ResponseStatusException(
                HttpStatus.TOO_MANY_REQUESTS,
                "Too many email requests. Try again later."
        );
    }

    private record RequestWindow(
            long startedAt,
            int requests
    ) {
    }
}

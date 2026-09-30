package com.lankaautocare.api.security;

import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

// Simple in-memory sliding-window limiter (per key, e.g. "forgot:<ip>").
// Good enough for a single server; a multi-server deployment would move this
// to a shared store such as Redis.
@Component
public class RequestRateLimiter {

    private final Map<String, Deque<Instant>> hits = new ConcurrentHashMap<>();

    // Records a hit and returns true if the key is still within `max` hits
    // over the last `windowSeconds`.
    public boolean allow(String key, int max, long windowSeconds) {
        Instant now = Instant.now();
        Instant cutoff = now.minusSeconds(windowSeconds);
        Deque<Instant> q = hits.computeIfAbsent(key, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && q.peekFirst().isBefore(cutoff)) q.pollFirst();
            if (q.size() >= max) return false;
            q.addLast(now);
            return true;
        }
    }
}

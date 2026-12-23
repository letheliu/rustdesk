package com.hhjc.api;

import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class LoginLimiter {
    private static final int MAX_PER_MINUTE = 5;
    private final Map<String, Deque<Instant>> byIp = new ConcurrentHashMap<>();

    public boolean allow(String ip) {
        Instant now = Instant.now();
        Deque<Instant> q = byIp.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && Duration.between(q.peekFirst(), now).toSeconds() >= 60) q.pollFirst();
            if (q.size() >= MAX_PER_MINUTE) return false;
            q.addLast(now);
            return true;
        }
    }

    public void reset() {
        byIp.clear();
    }
}

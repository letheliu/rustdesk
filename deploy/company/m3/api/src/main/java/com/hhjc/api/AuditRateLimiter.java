package com.hhjc.api;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class AuditRateLimiter {
    private static final int MAX_KEYS = 1024;
    private final int maxPerMinute;
    private final Map<String, Deque<Instant>> byIp = new ConcurrentHashMap<>();

    public AuditRateLimiter(@Value("${hhjc.audit-rate-per-minute:300}") int maxPerMinute) {
        this.maxPerMinute = maxPerMinute;
    }

    public boolean allow(String ip) {
        Instant now = Instant.now();
        if (byIp.size() > MAX_KEYS) {
            for (Map.Entry<String, Deque<Instant>> e : byIp.entrySet()) {
                Deque<Instant> q = e.getValue();
                boolean idle;
                synchronized (q) {
                    idle = q.isEmpty() || Duration.between(q.peekLast(), now).toSeconds() >= 60;
                }
                if (idle) byIp.remove(e.getKey(), q);
            }
        }
        Deque<Instant> q = byIp.computeIfAbsent(ip, k -> new ArrayDeque<>());
        synchronized (q) {
            while (!q.isEmpty() && Duration.between(q.peekFirst(), now).toSeconds() >= 60) q.pollFirst();
            if (q.size() >= maxPerMinute) return false;
            q.addLast(now);
            return true;
        }
    }

    public void reset() {
        byIp.clear();
    }
}

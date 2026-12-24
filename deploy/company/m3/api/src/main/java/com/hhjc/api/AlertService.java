package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.annotation.PreDestroy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

@Service
public class AlertService {
    private static final Logger log = LoggerFactory.getLogger(AlertService.class);
    private static final int QUEUE_CAPACITY = 64;
    private static final int MAX_KEYS = 1024;

    private final String webhook;
    private final Duration throttle;
    private final ObjectMapper mapper;
    private final HttpClient http;
    private final ThreadPoolExecutor executor;
    private final Map<String, Instant> lastSent = new ConcurrentHashMap<>();

    public AlertService(@Value("${hhjc.alert-webhook:}") String webhook,
                        @Value("${hhjc.alert-throttle-minutes:5}") long throttleMinutes,
                        ObjectMapper mapper) {
        this.webhook = webhook == null ? "" : webhook.trim();
        this.throttle = Duration.ofMinutes(Math.max(1, throttleMinutes));
        this.mapper = mapper;
        this.http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
        this.executor = new ThreadPoolExecutor(1, 1, 0L, TimeUnit.MILLISECONDS,
                new ArrayBlockingQueue<>(QUEUE_CAPACITY),
                r -> {
                    Thread t = new Thread(r, "hhjc-alert");
                    t.setDaemon(true);
                    return t;
                },
                (r, ex) -> log.warn("alert queue full, dropping alert"));
        if (this.webhook.isEmpty()) {
            log.info("alerts disabled: HHJC_ALERT_WEBHOOK is empty");
        } else {
            log.info("alerts enabled");
        }
    }

    public void alert(String key, String text) {
        if (webhook.isEmpty()) return;
        Instant now = Instant.now();
        if (lastSent.size() > MAX_KEYS) {
            for (Map.Entry<String, Instant> e : lastSent.entrySet()) {
                if (Duration.between(e.getValue(), now).compareTo(throttle) >= 0) {
                    lastSent.remove(e.getKey(), e.getValue());
                }
            }
        }
        boolean[] send = {false};
        lastSent.compute(key, (k, prev) -> {
            if (prev != null && Duration.between(prev, now).compareTo(throttle) < 0) return prev;
            send[0] = true;
            return now;
        });
        if (!send[0]) return;
        String body;
        try {
            body = mapper.writeValueAsString(Map.of("text", "hhjc-api: " + text));
        } catch (Exception e) {
            log.warn("alert serialization failed");
            return;
        }
        executor.execute(() -> post(body));
    }

    private void post(String body) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(webhook))
                    .timeout(Duration.ofSeconds(10))
                    .header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString(body))
                    .build();
            HttpResponse<Void> resp = http.send(req, HttpResponse.BodyHandlers.discarding());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                log.warn("alert webhook returned status {}", resp.statusCode());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            log.warn("alert webhook failed: {}", e.getClass().getSimpleName());
        }
    }

    @PreDestroy
    public void shutdown() {
        executor.shutdownNow();
    }
}

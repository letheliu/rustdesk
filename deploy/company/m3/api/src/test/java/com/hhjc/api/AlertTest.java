package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertTest {
    HttpServer server;
    final List<String> received = new CopyOnWriteArrayList<>();
    CountDownLatch latch;

    int startServer(int status, int expected) throws Exception {
        latch = new CountDownLatch(expected);
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/hook", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            received.add(new String(body, StandardCharsets.UTF_8));
            exchange.sendResponseHeaders(status, -1);
            exchange.close();
            latch.countDown();
        });
        server.start();
        return server.getAddress().getPort();
    }

    @AfterEach
    void stopServer() {
        if (server != null) server.stop(0);
    }

    @Test
    void sendsJsonPayloadToWebhook() throws Exception {
        int port = startServer(200, 1);
        AlertService alerts = new AlertService("http://127.0.0.1:" + port + "/hook", 5, new ObjectMapper());
        try {
            alerts.alert("k1", "测试消息");
            assertTrue(latch.await(3, TimeUnit.SECONDS));
            assertEquals("{\"text\":\"hhjc-api: 测试消息\"}", received.get(0));
        } finally {
            alerts.shutdown();
        }
    }

    @Test
    void sameKeyIsThrottledButOtherKeyIsSent() throws Exception {
        int port = startServer(200, 2);
        AlertService alerts = new AlertService("http://127.0.0.1:" + port + "/hook", 5, new ObjectMapper());
        try {
            alerts.alert("same", "第一条");
            alerts.alert("same", "被限频");
            alerts.alert("other", "第二条");
            assertTrue(latch.await(3, TimeUnit.SECONDS));
            Thread.sleep(200);
            assertEquals(2, received.size());
            assertTrue(received.stream().anyMatch(b -> b.contains("第一条")));
            assertTrue(received.stream().anyMatch(b -> b.contains("第二条")));
            assertFalse(received.stream().anyMatch(b -> b.contains("被限频")));
        } finally {
            alerts.shutdown();
        }
    }

    @Test
    void emptyWebhookSendsNothing() throws Exception {
        startServer(200, 1);
        AlertService alerts = new AlertService("", 5, new ObjectMapper());
        try {
            alerts.alert("k", "ignored");
            Thread.sleep(300);
            assertEquals(0, received.size());
        } finally {
            alerts.shutdown();
        }
    }

    @Test
    void non2xxResponseIsSwallowed() throws Exception {
        int port = startServer(500, 1);
        AlertService alerts = new AlertService("http://127.0.0.1:" + port + "/hook", 5, new ObjectMapper());
        try {
            alerts.alert("k", "boom");
            assertTrue(latch.await(3, TimeUnit.SECONDS));
        } finally {
            alerts.shutdown();
        }
    }
}

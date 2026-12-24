package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;

import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Import(AlertTriggerTest.ClockConfig.class)
class AlertTriggerTest extends ApiTestBase {
    static final String PW = "Str0ng-Pass!word";
    static final ZoneId CST = ZoneId.of("Asia/Shanghai");

    @MockitoBean AlertService alertService;
    @Autowired MutableClock mutableClock;

    static class MutableClock extends Clock {
        volatile Instant instant =
                ZonedDateTime.of(2026, 12, 21, 12, 0, 0, 0, CST).toInstant();

        void set(ZonedDateTime t) {
            instant = t.toInstant();
        }

        @Override public ZoneId getZone() { return ZoneOffset.UTC; }
        @Override public Clock withZone(ZoneId zone) { return this; }
        @Override public Instant instant() { return instant; }
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class ClockConfig {
        @Bean MutableClock mutableClock() { return new MutableClock(); }
        @Bean @Primary Clock testClock(MutableClock c) { return c; }
    }

    @BeforeEach
    void resetClock() {
        mutableClock.set(ZonedDateTime.of(2026, 12, 21, 12, 0, 0, 0, CST));
    }

    private void login(String username, String password, String ip) throws Exception {
        mvc.perform(post("/api/login").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", ip)
                        .content(mapper.writeValueAsString(Map.of("username", username, "password", password))));
    }

    @Test
    void sixthLoginFromSameIpAlertsRateLimit() throws Exception {
        createEmployee("alice", PW, false, "Alice");
        for (int i = 0; i < 5; i++) {
            login("alice", "Wrong-Pass!x9", "10.99.0.1");
        }
        mvc.perform(post("/api/login").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", "10.99.0.1")
                        .content(mapper.writeValueAsString(Map.of("username", "alice", "password", PW))))
                .andExpect(status().isTooManyRequests());
        verify(alertService).alert(eq("login-rate:10.99.0.1"), contains("登录尝试过于频繁 ip=10.99.0.1 username=alice"));
    }

    @Test
    void tenthFailureLocksAccountAndAlerts() throws Exception {
        createEmployee("alice", PW, false, "Alice");
        for (int i = 0; i < 10; i++) {
            login("alice", "Wrong-Pass!x9", "10.98.0." + i);
        }
        verify(alertService).alert(eq("login-locked:alice"), contains("账号 alice 因连续登录失败被锁定 15 分钟 ip=10.98.0.9"));
    }

    @Test
    void alarmAuditAlertsWithDeviceAndType() throws Exception {
        Map<String, Object> alarm = new LinkedHashMap<>();
        alarm.put("id", "999888777");
        alarm.put("typ", 1);
        alarm.put("info", "{\"x\":1}");
        alarm.put("nonce", "n-alarm");
        mvc.perform(post("/api/audit/alarm").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", "10.97.0.1")
                        .content(mapper.writeValueAsString(alarm)))
                .andExpect(status().isOk());
        verify(alertService).alert(eq("alarm:999888777:1"), contains("设备告警 device=999888777 typ=1 info={\"x\":1}"));
    }

    @Test
    void offHoursConnectionAlertsOnlyOutsideWorkHours() throws Exception {
        Map<String, Object> day = new LinkedHashMap<>();
        day.put("id", "100111222");
        day.put("action", "new");
        day.put("nonce", "n-day");
        mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", "10.96.0.1")
                        .content(mapper.writeValueAsString(day)))
                .andExpect(status().isOk());
        verify(alertService, never()).alert(anyString(), anyString());

        mutableClock.set(ZonedDateTime.of(2026, 12, 21, 20, 30, 0, 0, CST));
        Map<String, Object> night = new LinkedHashMap<>();
        night.put("id", "100111222");
        night.put("action", "new");
        night.put("nonce", "n-night");
        mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", "10.96.0.1")
                        .content(mapper.writeValueAsString(night)))
                .andExpect(status().isOk());
        verify(alertService).alert(eq("offhours:100111222"),
                contains("非工作时间连接 device=100111222 src_ip=10.96.0.1"));
    }

    @Test
    void unhandledErrorAlertsApi5xx() {
        ApiErrorHandler handler = new ApiErrorHandler(alertService);
        handler.other(new IllegalStateException("boom"));
        verify(alertService).alert(eq("api5xx:IllegalStateException"), contains("API 5xx: IllegalStateException"));
    }
}

package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@TestPropertySource(properties = "hhjc.audit-rate-per-minute=2")
class AuditRateLimitTest extends ApiTestBase {
    static final String DEVICE = "100111222";

    @BeforeEach
    void seed() {
        createDevice(DEVICE, "dev-1", "Windows 11", "devuser", "开发机");
    }

    @Test
    void requestsOverPerMinuteLimitGet429AndAreNotStored() throws Exception {
        for (int i = 1; i <= 2; i++) {
            mvc.perform(post("/api/audit/conn").header("X-Real-IP", "10.5.0.1")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content("{\"id\":\"" + DEVICE + "\",\"nonce\":\"rl-" + i + "\"}"))
                    .andExpect(status().isOk());
        }
        mvc.perform(post("/api/audit/conn").header("X-Real-IP", "10.5.0.1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"" + DEVICE + "\",\"nonce\":\"rl-3\"}"))
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").value("请求过于频繁，请稍后再试"));
        assertEquals(2L, jdbc.sql("SELECT COUNT(*) FROM audit_log").query(Long.class).single());

        mvc.perform(post("/api/audit/file").header("X-Real-IP", "10.5.0.2")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"" + DEVICE + "\",\"type\":0,\"nonce\":\"rl-4\"}"))
                .andExpect(status().isOk());
        assertEquals(3L, jdbc.sql("SELECT COUNT(*) FROM audit_log").query(Long.class).single());
    }
}

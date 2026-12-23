package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.Map;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuthFlowTest extends ApiTestBase {

    static final String PW = "Str0ng-Pass!word";

    @BeforeEach
    void seed() {
        createEmployee("alice", PW, false, "Alice");
    }

    private org.springframework.test.web.servlet.ResultActions loginPost(String username, String password, String ip)
            throws Exception {
        return mvc.perform(post("/api/login").contentType(MediaType.APPLICATION_JSON).header("X-Real-IP", ip)
                .content(mapper.writeValueAsString(Map.of("username", username, "password", password))));
    }

    @Test
    void loginReturnsClientContractShape() throws Exception {
        mvc.perform(post("/api/login").contentType(MediaType.APPLICATION_JSON).header("X-Real-IP", "10.0.0.1")
                        .content(mapper.writeValueAsString(Map.of("username", "alice", "password", PW,
                                "id", "501167755", "uuid", "uuid-1"))))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.type").value("access_token"))
                .andExpect(jsonPath("$.access_token").isNotEmpty())
                .andExpect(jsonPath("$.user.name").value("alice"))
                .andExpect(jsonPath("$.user.display_name").value("Alice"))
                .andExpect(jsonPath("$.user.status").value(1))
                .andExpect(jsonPath("$.user.is_admin").value(false));
        long ok = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'login' AND result = 'success'")
                .query(Long.class).single();
        assertEquals(1L, ok);
    }

    @Test
    void wrongPasswordReturns401WithErrorField() throws Exception {
        loginPost("alice", "Wrong-Pass!x9", "10.0.0.2")
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").isNotEmpty());
        long failures = jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'login' AND result = 'failure'")
                .query(Long.class).single();
        assertEquals(1L, failures);
    }

    @Test
    void accountLocksAfterTenFailures() throws Exception {
        for (int i = 0; i < 10; i++) {
            loginPost("alice", "Wrong-Pass!x9", "10.1.0." + i).andExpect(status().isUnauthorized());
        }
        loginPost("alice", PW, "10.1.1.1")
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.error").value(containsString("锁定")));
    }

    @Test
    void wrongPasswordWhileLockedStillReturns423AndKeepsLock() throws Exception {
        for (int i = 0; i < 10; i++) {
            loginPost("alice", "Wrong-Pass!x9", "10.4.0." + i).andExpect(status().isUnauthorized());
        }
        loginPost("alice", "Wrong-Pass!x9", "10.4.1.1")
                .andExpect(status().isLocked())
                .andExpect(jsonPath("$.error").value(containsString("锁定")));
        long locked = jdbc.sql("SELECT COUNT(*) FROM employee WHERE username = 'alice' AND locked_until IS NOT NULL")
                .query(Long.class).single();
        assertEquals(1L, locked);
    }

    @Test
    void sameIpLimitedToFiveAttemptsPerMinute() throws Exception {
        for (int i = 0; i < 5; i++) {
            loginPost("nobody" + i, "Wrong-Pass!x9", "10.2.0.1").andExpect(status().isUnauthorized());
        }
        loginPost("alice", PW, "10.2.0.1")
                .andExpect(status().isTooManyRequests())
                .andExpect(jsonPath("$.error").isNotEmpty());
    }

    @Test
    void currentUserReturnsPayloadAndLogoutRevokesToken() throws Exception {
        String token = loginToken("alice", PW, "10.3.0.1");
        mvc.perform(post("/api/currentUser").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"1\",\"uuid\":\"u\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("alice"))
                .andExpect(jsonPath("$.is_admin").value(false))
                .andExpect(jsonPath("$.error").doesNotExist());
        mvc.perform(post("/api/logout").header("Authorization", bearer(token))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"1\",\"uuid\":\"u\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        mvc.perform(post("/api/currentUser").header("Authorization", bearer(token)))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void currentUserWithoutTokenIs401() throws Exception {
        mvc.perform(post("/api/currentUser")).andExpect(status().isUnauthorized());
    }

    @Test
    void loginOptionsIsEmptyArray() throws Exception {
        mvc.perform(get("/api/login-options")).andExpect(status().isOk()).andExpect(content().json("[]"));
    }
}

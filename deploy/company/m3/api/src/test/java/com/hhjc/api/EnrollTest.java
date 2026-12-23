package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.LinkedHashMap;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class EnrollTest extends ApiTestBase {

    static final String TOKEN = "enroll-token-for-tests-0001";
    static final String DEV_PW = "Dev-Pass!word-1234";
    static final String DEV_PW2 = "Second-Pass!word-5678";

    @BeforeEach
    void seed() {
        jdbc.sql("INSERT INTO enroll_token(token_sha256, label) VALUES (:h, :l)")
                .param("h", Hashes.sha256Hex(TOKEN)).param("l", "test-batch").update();
    }

    String body(String id, String hostname, String password) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", id);
        m.put("hostname", hostname);
        m.put("password", password);
        return Jsons.write(mapper, m);
    }

    @Test
    void firstEnrollStoresDeviceCredentialAndAudit() throws Exception {
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", TOKEN)
                        .header("X-Real-IP", "10.6.0.1")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1", DEV_PW)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        assertEquals("dev-1", jdbc.sql("SELECT hostname FROM device WHERE rustdesk_id = '100111222'")
                .query(String.class).single());
        String ciphertext = jdbc.sql("SELECT password_ciphertext FROM device_credential").query(String.class).single();
        assertEquals(DEV_PW, secretBox.decrypt(ciphertext));
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE detail LIKE :p")
                .param("p", "%" + DEV_PW + "%").query(Long.class).single());
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'enroll' AND result = 'success'")
                .query(Long.class).single());
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM enroll_token WHERE used_at IS NOT NULL")
                .query(Long.class).single());
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM address_book_peer WHERE profile_guid = 'shared-development'")
                .query(Long.class).single());
    }

    @Test
    void repeatedEnrollIsIdempotentAndRotatesPassword() throws Exception {
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1", DEV_PW)))
                .andExpect(status().isOk());
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1b", DEV_PW2)))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.ok").value(true));

        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM device WHERE rustdesk_id = '100111222'")
                .query(Long.class).single());
        assertEquals("dev-1b", jdbc.sql("SELECT hostname FROM device WHERE rustdesk_id = '100111222'")
                .query(String.class).single());
        String ciphertext = jdbc.sql("SELECT password_ciphertext FROM device_credential").query(String.class).single();
        assertEquals(DEV_PW2, secretBox.decrypt(ciphertext));
        assertEquals(2L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'enroll' AND result = 'success'")
                .query(Long.class).single());
    }

    @Test
    void badTokenIsRejectedAndAudited() throws Exception {
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", "wrong-token")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1", DEV_PW)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("装机令牌无效"));
        jdbc.sql("UPDATE enroll_token SET active = FALSE").update();
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1", DEV_PW)))
                .andExpect(status().isForbidden());
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM device").query(Long.class).single());
        assertEquals(2L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'enroll' AND result = 'failure'")
                .query(Long.class).single());
    }

    @Test
    void missingTokenIsRejected() throws Exception {
        mvc.perform(post("/api/enroll")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1", DEV_PW)))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.error").value("缺少装机令牌"));
    }

    @Test
    void weakPasswordOrBadIdIsRejected() throws Exception {
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("100111222", "dev-1", "weak-pass")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("设备密码强度不足"));
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", TOKEN)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(body("not-a-number", "dev-1", DEV_PW)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("设备 ID 格式不正确"));
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM device").query(Long.class).single());
    }
}

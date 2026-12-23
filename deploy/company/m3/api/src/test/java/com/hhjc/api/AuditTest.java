package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AuditTest extends ApiTestBase {
    static final String DEVICE = "100111222";
    static final String PW = "Str0ng-Pass!word";

    String token;

    @BeforeEach
    void seed() throws Exception {
        createDevice(DEVICE, "dev-1", "Windows 11", "devuser", "开发机");
        createEmployee("alice", PW, false, "Alice");
        token = loginToken("alice", PW, "10.7.0.1");
    }

    String connBody(String action, String nonce) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", DEVICE);
        m.put("uuid", "u-1");
        m.put("conn_id", 42);
        m.put("session_id", "sess-1");
        m.put("nonce", nonce);
        if (action != null) m.put("action", action);
        return Jsons.write(mapper, m);
    }

    @Test
    void connNewAndCloseAreStoredWithDevice() throws Exception {
        mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                        .content(connBody("new", "nonce-1")))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                        .content(connBody("close", "nonce-2")))
                .andExpect(status().isOk())
                .andExpect(content().string(""));

        assertEquals(1L, countByAction("conn:new"));
        assertEquals(1L, countByAction("conn:close"));
        assertEquals(2L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE device_id IS NOT NULL")
                .query(Long.class).single());
    }

    @Test
    void oversizedNoteDetailIsTruncated() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", DEVICE);
        m.put("nonce", "nonce-big");
        m.put("note", "a".repeat(10000));
        mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, m)))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        long len = jdbc.sql("SELECT LENGTH(detail) FROM audit_log WHERE nonce = 'nonce-big'")
                .query(Long.class).single();
        assertTrue(len <= 4096);
    }

    @Test
    void nonceIsDeduplicated() throws Exception {
        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                            .content(connBody("new", "nonce-dup")))
                    .andExpect(status().isOk())
                    .andExpect(content().string(""));
        }
        assertEquals(1L, countByAction("conn:new"));
    }

    @Test
    void connAuthRecordWithoutActionIsStoredAsAuth() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", DEVICE);
        m.put("uuid", "u-1");
        m.put("conn_id", 42);
        m.put("session_id", "sess-1");
        m.put("nonce", "nonce-auth");
        m.put("peer", List.of("300333444", "other"));
        m.put("type", 0);
        m.put("primary_auth", 3);
        m.put("two_factor", 0);
        mvc.perform(post("/api/audit/conn").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, m)))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        String detail = jdbc.sql("SELECT detail FROM audit_log WHERE action = 'conn:auth'")
                .query(String.class).single();
        assertTrue(detail.contains("\"primary_auth\":3"));
    }

    @Test
    void fileAuditMapsTypeToAction() throws Exception {
        Map<String, Object> send = new LinkedHashMap<>();
        send.put("id", DEVICE);
        send.put("uuid", "u-1");
        send.put("peer_id", "300333444");
        send.put("conn_id", 7);
        send.put("type", 0);
        send.put("path", "C:\\temp");
        send.put("is_file", false);
        send.put("info", "{\"num\":1}");
        send.put("nonce", "nonce-f1");
        mvc.perform(post("/api/audit/file").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, send)))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        Map<String, Object> recv = new LinkedHashMap<>(send);
        recv.put("type", 1);
        recv.put("nonce", "nonce-f2");
        mvc.perform(post("/api/audit/file").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, recv)))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        assertEquals(1L, countByAction("file:send"));
        assertEquals(1L, countByAction("file:receive"));
    }

    @Test
    void alarmAuditCarriesTypeInActionAndUnknownDeviceIsStillStored() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", "999888777");
        m.put("uuid", "u-9");
        m.put("typ", 1);
        m.put("info", "{}");
        m.put("conn_id", 1);
        m.put("nonce", "nonce-a1");
        mvc.perform(post("/api/audit/alarm").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, m)))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        assertEquals(1L, countByAction("alarm:1"));
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'alarm:1' AND device_id IS NULL")
                .query(Long.class).single());
    }

    @Test
    void activeConnReturnsJsonNullAndNeedsLogin() throws Exception {
        mvc.perform(get("/api/audit/conn/active").param("id", "300333444")
                        .param("session_id", "s").param("conn_type", "0"))
                .andExpect(status().isUnauthorized())
                .andExpect(jsonPath("$.error").exists());
        mvc.perform(get("/api/audit/conn/active").param("id", "300333444")
                        .param("session_id", "s").param("conn_type", "0")
                        .header("Authorization", bearer(token)))
                .andExpect(status().isOk())
                .andExpect(content().string("null"));
    }

    @Test
    void putAuditNoteStoresNoteForEmployee() throws Exception {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("guid", "guid-1");
        m.put("note", "客户回访完成");
        mvc.perform(put("/api/audit").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, m)))
                .andExpect(status().isUnauthorized());
        mvc.perform(put("/api/audit").contentType(MediaType.APPLICATION_JSON)
                        .header("Authorization", bearer(token))
                        .content(Jsons.write(mapper, m)))
                .andExpect(status().isOk())
                .andExpect(content().string(""));
        String detail = jdbc.sql("SELECT detail FROM audit_log WHERE action = 'conn:note'")
                .query(String.class).single();
        assertTrue(detail.contains("guid-1"));
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'conn:note' AND employee_id IS NOT NULL")
                .query(Long.class).single());
    }

    private long countByAction(String action) {
        return jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = :a").param("a", action)
                .query(Long.class).single();
    }
}

package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class DeviceTest extends ApiTestBase {

    static final String DEVICE = "100111222";

    @BeforeEach
    void seed() {
        createDevice(DEVICE, "dev-1", "Windows 11", "devuser", "开发机");
    }

    @Test
    void heartbeatUpdatesLastSeenAndConnectionCount() throws Exception {
        Map<String, Object> hb = new LinkedHashMap<>();
        hb.put("id", DEVICE);
        hb.put("uuid", "u-1");
        hb.put("ver", 123456);
        hb.put("conns", List.of(1, 2, 3));
        hb.put("modified_at", 0);
        mvc.perform(post("/api/heartbeat").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, hb)))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));

        assertEquals(123456L, jdbc.sql("SELECT version_int FROM heartbeat").query(Long.class).single());
        assertEquals(3, jdbc.sql("SELECT conns FROM heartbeat").query(Integer.class).single().intValue());
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM device WHERE last_seen_at IS NULL").query(Long.class).single());
    }

    @Test
    void heartbeatForUnknownDeviceIsStillEmptyObject() throws Exception {
        mvc.perform(post("/api/heartbeat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"999888777\",\"ver\":1}"))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM heartbeat").query(Long.class).single());
    }

    @Test
    void sysinfoStoresFieldsAndReturnsExactText() throws Exception {
        Map<String, Object> si = new LinkedHashMap<>();
        si.put("id", DEVICE);
        si.put("uuid", "u-1");
        si.put("version", "1.5.5");
        si.put("os", "Windows 11 / 23H2");
        si.put("hostname", "dev-1-win");
        si.put("username", "devuser2");
        si.put("cpu", "8/4 cores");
        si.put("memory", "16GB");
        mvc.perform(post("/api/sysinfo").contentType(MediaType.APPLICATION_JSON)
                        .content(Jsons.write(mapper, si)))
                .andExpect(status().isOk())
                .andExpect(content().string("SYSINFO_UPDATED"));

        assertEquals("dev-1-win", jdbc.sql("SELECT hostname FROM device WHERE rustdesk_id = :r")
                .param("r", DEVICE).query(String.class).single());
        assertEquals("devuser2", jdbc.sql("SELECT os_user FROM device WHERE rustdesk_id = :r")
                .param("r", DEVICE).query(String.class).single());
        assertEquals("Windows 11 / 23H2", jdbc.sql("SELECT platform FROM device WHERE rustdesk_id = :r")
                .param("r", DEVICE).query(String.class).single());
        assertTrue(jdbc.sql("SELECT sysinfo_json FROM device WHERE rustdesk_id = :r")
                .param("r", DEVICE).query(String.class).single().contains("16GB"));
    }

    @Test
    void sysinfoForUnknownDeviceReturnsIdNotFound() throws Exception {
        mvc.perform(post("/api/sysinfo").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"999888777\",\"version\":\"1.5.5\"}"))
                .andExpect(status().isOk())
                .andExpect(content().string("ID_NOT_FOUND"));
    }

    @Test
    void sysinfoVerReturnsVersionString() throws Exception {
        mvc.perform(post("/api/sysinfo_ver"))
                .andExpect(status().isOk())
                .andExpect(content().string("1"));
    }
}

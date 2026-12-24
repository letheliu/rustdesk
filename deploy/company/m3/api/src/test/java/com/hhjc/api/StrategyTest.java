package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class StrategyTest extends ApiTestBase {
    static final String DEVICE = "100111222";
    long deviceId;

    @BeforeEach
    void seed() {
        deviceId = createDevice(DEVICE, "dev-1", "Windows 11", "devuser", "开发机");
    }

    @Test
    void heartbeatStoresConnIdsAndDeliversStrategyOnlyWhenModifiedAtDiffers() throws Exception {
        jdbc.sql("""
                INSERT INTO device_strategy(device_id, config_options_json, modified_at)
                VALUES (:d, '{"enable-audio":"N"}', 1700000000000)
                """).param("d", deviceId).update();

        mvc.perform(post("/api/heartbeat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"100111222\",\"ver\":1,\"conns\":[101,102],\"modified_at\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$['strategy']['config_options']['enable-audio']").value("N"))
                .andExpect(jsonPath("$.modified_at").value(1700000000000L));
        assertEquals("[101,102]", jdbc.sql("SELECT conn_ids_json FROM heartbeat WHERE device_id = :d")
                .param("d", deviceId).query(String.class).single());

        mvc.perform(post("/api/heartbeat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"100111222\",\"modified_at\":1700000000000}"))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
    }

    @Test
    void pendingDisconnectIsDeliveredOnceAndAudited() throws Exception {
        jdbc.sql("INSERT INTO device_disconnect(device_id, conn_id) VALUES (:d, 101), (:d, 102)")
                .param("d", deviceId).update();

        mvc.perform(post("/api/heartbeat").contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", "10.3.3.3")
                        .content("{\"id\":\"100111222\",\"modified_at\":0}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.disconnect[0]").value(101))
                .andExpect(jsonPath("$.disconnect[1]").value(102));
        assertEquals(1L, jdbc.sql("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'disconnect' AND result = 'success' AND device_id = :d
                  AND detail = 'conn_ids=101,102' AND src_ip = '10.3.3.3'
                """).param("d", deviceId).query(Long.class).single());

        mvc.perform(post("/api/heartbeat").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"id\":\"100111222\",\"modified_at\":0}"))
                .andExpect(status().isOk())
                .andExpect(content().string("{}"));
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM audit_log WHERE action = 'disconnect'")
                .query(Long.class).single());
    }
}

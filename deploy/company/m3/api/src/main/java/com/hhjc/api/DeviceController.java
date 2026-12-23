package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.Map;

@RestController
public class DeviceController {
    static final String SYSINFO_UPDATED = "SYSINFO_UPDATED";
    static final String ID_NOT_FOUND = "ID_NOT_FOUND";
    static final String SYSINFO_VERSION = "1";

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;

    public DeviceController(JdbcClient jdbc, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.mapper = mapper;
    }

    @PostMapping("/api/heartbeat")
    Map<String, Object> heartbeat(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> b = body == null ? Map.of() : body;
        Long deviceId = DeviceIds.find(jdbc, Bodies.str(b, "id"));
        if (deviceId != null) {
            Long version = asLong(b.get("ver"));
            int conns = b.get("conns") instanceof List<?> list ? list.size() : 0;
            jdbc.sql("""
                            INSERT INTO heartbeat(device_id, last_seen_at, version_int, conns)
                            VALUES (:d, now(), CAST(:v AS BIGINT), :c)
                            ON CONFLICT (device_id) DO UPDATE SET
                                last_seen_at = now(), version_int = EXCLUDED.version_int, conns = EXCLUDED.conns
                            """)
                    .param("d", deviceId).param("v", version).param("c", conns).update();
            jdbc.sql("UPDATE device SET last_seen_at = now() WHERE id = :d").param("d", deviceId).update();
        }
        return Map.of();
    }

    @PostMapping(value = "/api/sysinfo", produces = MediaType.TEXT_PLAIN_VALUE)
    String sysinfo(@RequestBody(required = false) Map<String, Object> body) {
        Map<String, Object> b = body == null ? Map.of() : body;
        Long deviceId = DeviceIds.find(jdbc, Bodies.str(b, "id"));
        if (deviceId == null) return ID_NOT_FOUND;
        jdbc.sql("""
                        UPDATE device SET
                            hostname = COALESCE(NULLIF(:h, ''), hostname),
                            platform = COALESCE(NULLIF(:p, ''), platform),
                            os_user = COALESCE(NULLIF(:u, ''), os_user),
                            sysinfo_json = :j,
                            last_seen_at = now()
                        WHERE id = :d
                        """)
                .param("h", Bodies.str(b, "hostname").trim())
                .param("p", Bodies.str(b, "os").trim())
                .param("u", Bodies.str(b, "username").trim())
                .param("j", Jsons.write(mapper, b))
                .param("d", deviceId)
                .update();
        return SYSINFO_UPDATED;
    }

    @PostMapping(value = "/api/sysinfo_ver", produces = MediaType.TEXT_PLAIN_VALUE)
    String sysinfoVer() {
        return SYSINFO_VERSION;
    }

    private static Long asLong(Object v) {
        if (v instanceof Number n) return n.longValue();
        if (v instanceof String s && !s.isBlank()) {
            try {
                return Long.parseLong(s.trim());
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }
}

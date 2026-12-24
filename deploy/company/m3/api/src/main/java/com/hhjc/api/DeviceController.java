package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
public class DeviceController {
    static final String SYSINFO_UPDATED = "SYSINFO_UPDATED";
    static final String ID_NOT_FOUND = "ID_NOT_FOUND";
    static final String SYSINFO_VERSION = "1";

    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;

    public DeviceController(JdbcClient jdbc, ObjectMapper mapper, AuditService audit) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.audit = audit;
    }

    @PostMapping("/api/heartbeat")
    Map<String, Object> heartbeat(@RequestBody(required = false) Map<String, Object> body,
                                  HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        Long deviceId = DeviceIds.find(jdbc, Bodies.str(b, "id"));
        if (deviceId != null) {
            Long version = asLong(b.get("ver"));
            List<Integer> connIds = asIntList(b.get("conns"));
            jdbc.sql("""
                            INSERT INTO heartbeat(device_id, last_seen_at, version_int, conns, conn_ids_json)
                            VALUES (:d, now(), CAST(:v AS BIGINT), :c, :ids)
                            ON CONFLICT (device_id) DO UPDATE SET
                                last_seen_at = now(), version_int = EXCLUDED.version_int,
                                conns = EXCLUDED.conns, conn_ids_json = EXCLUDED.conn_ids_json
                            """)
                    .param("d", deviceId).param("v", version).param("c", connIds.size())
                    .param("ids", Jsons.write(mapper, connIds)).update();
            jdbc.sql("UPDATE device SET last_seen_at = now() WHERE id = :d").param("d", deviceId).update();
        }
        Map<String, Object> resp = new LinkedHashMap<>();
        if (deviceId != null) {
            addStrategy(deviceId, b.get("modified_at"), resp);
            addDisconnect(deviceId, req, resp);
        }
        return resp;
    }

    private void addStrategy(long deviceId, Object requestModifiedAt, Map<String, Object> resp) {
        record Row(String json, long modifiedAt) {}
        Row row = jdbc.sql("SELECT config_options_json, modified_at FROM device_strategy WHERE device_id = :d")
                .param("d", deviceId)
                .query((rs, n) -> new Row(rs.getString("config_options_json"), rs.getLong("modified_at")))
                .optional().orElse(null);
        if (row == null || asLongOrZero(requestModifiedAt) == row.modifiedAt()) return;
        Object options;
        try {
            options = mapper.readValue(row.json(), Map.class);
        } catch (Exception e) {
            options = Map.of();
        }
        resp.put("strategy", Map.of("config_options", options));
        resp.put("modified_at", row.modifiedAt());
    }

    private void addDisconnect(long deviceId, HttpServletRequest req, Map<String, Object> resp) {
        List<Integer> ids = jdbc.sql("""
                        UPDATE device_disconnect SET delivered_at = now()
                        WHERE device_id = :d AND delivered_at IS NULL
                        RETURNING conn_id
                        """)
                .param("d", deviceId).query(Integer.class).list();
        if (ids.isEmpty()) return;
        resp.put("disconnect", ids);
        String detail = "conn_ids=" + ids.stream().map(String::valueOf).collect(Collectors.joining(","));
        audit.write(null, deviceId, "disconnect", "success", RequestIps.clientIp(req), "", detail, null);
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

    private static List<Integer> asIntList(Object v) {
        if (!(v instanceof List<?> list)) return List.of();
        List<Integer> out = new ArrayList<>();
        for (Object item : list) {
            Long n = asLong(item);
            if (n != null && n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) out.add(n.intValue());
        }
        return out;
    }

    private static long asLongOrZero(Object v) {
        Long n = asLong(v);
        return n == null ? 0L : n;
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

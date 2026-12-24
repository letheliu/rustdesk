package com.hhjc.api;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class AbController {
    static final String SHARED_GUID = "shared-development";

    private final JdbcClient jdbc;
    private final SecretBox box;
    private final AuditService audit;
    private final ObjectMapper mapper;

    public AbController(JdbcClient jdbc, SecretBox box, AuditService audit, ObjectMapper mapper) {
        this.jdbc = jdbc;
        this.box = box;
        this.audit = audit;
        this.mapper = mapper;
    }

    @PostMapping("/api/ab/personal")
    Map<String, Object> personal(@RequestAttribute("principal") AuthPrincipal p, HttpServletRequest req) {
        String guid = personalGuid(p.employeeId());
        audit.write(p.employeeId(), null, "ab_personal", "success", RequestIps.clientIp(req), "",
                "guid=" + guid, null);
        return Map.of("guid", guid);
    }

    @PostMapping("/api/ab/settings")
    Map<String, Object> settings() {
        return Map.of("max_peer_one_ab", 0);
    }

    @PostMapping("/api/ab/shared/profiles")
    Map<String, Object> profiles(@RequestParam(defaultValue = "1") int current,
                                 @RequestParam(defaultValue = "100") int pageSize,
                                 @RequestAttribute("principal") AuthPrincipal p,
                                 HttpServletRequest req) {
        List<Map<String, Object>> rows = jdbc.sql(
                        "SELECT guid, name, owner, note, info_json, rule FROM address_book_profile ORDER BY name")
                .query((rs, n) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("guid", rs.getString("guid"));
                    m.put("name", rs.getString("name"));
                    m.put("owner", rs.getString("owner"));
                    m.put("note", rs.getString("note"));
                    m.put("info", parseInfo(rs.getString("info_json")));
                    m.put("rule", rs.getInt("rule"));
                    return m;
                }).list();
        audit.write(p.employeeId(), null, "ab_profiles", "success", RequestIps.clientIp(req), "",
                "count=" + rows.size(), null);
        return Pages.of(rows, current, pageSize);
    }

    @PostMapping("/api/ab/peers")
    Map<String, Object> peers(@RequestParam(defaultValue = "1") int current,
                              @RequestParam(defaultValue = "100") int pageSize,
                              @RequestParam("ab") String ab,
                              @RequestAttribute("principal") AuthPrincipal p,
                              HttpServletRequest req) {
        String ip = RequestIps.clientIp(req);
        if (ab.equals(personalGuid(p.employeeId()))) {
            audit.write(p.employeeId(), null, "ab_peers", "success", ip, "", "ab=" + ab + " count=0", null);
            return Pages.of(List.of(), current, pageSize);
        }
        if (!ab.equals(SHARED_GUID)) throw ApiException.notFound("地址簿不存在");
        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT d.id, d.rustdesk_id, d.hostname, d.platform, d.os_user, d.device_group,
                               COALESCE(ap.alias, '') AS alias, COALESCE(ap.note, '') AS note,
                               COALESCE(ap.tags_json, '[]') AS tags_json,
                               dc.password_ciphertext
                        FROM employee_device ed
                        JOIN device d ON d.id = ed.device_id
                        LEFT JOIN address_book_peer ap ON ap.device_id = d.id AND ap.profile_guid = :ab
                        LEFT JOIN device_credential dc ON dc.device_id = d.id
                        WHERE ed.employee_id = :e
                        ORDER BY d.id
                        """)
                .param("ab", ab).param("e", p.employeeId())
                .query((rs, n) -> {
                    long deviceId = rs.getLong("id");
                    String ciphertext = rs.getString("password_ciphertext");
                    String password = ciphertext == null || ciphertext.isBlank() ? "" : box.decrypt(ciphertext);
                    if (!password.isEmpty()) {
                        audit.write(p.employeeId(), deviceId, "password_issued", "success", ip, "",
                                "ab=" + ab, null);
                    }
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getString("rustdesk_id"));
                    m.put("hash", "");
                    m.put("password", password);
                    m.put("username", rs.getString("os_user"));
                    m.put("hostname", rs.getString("hostname"));
                    m.put("platform", rs.getString("platform"));
                    m.put("alias", rs.getString("alias"));
                    m.put("tags", parseTags(rs.getString("tags_json")));
                    m.put("forceAlwaysRelay", "false");
                    m.put("rdpPort", "");
                    m.put("rdpUsername", "");
                    m.put("loginName", "");
                    m.put("device_group_name", rs.getString("device_group"));
                    m.put("note", rs.getString("note"));
                    m.put("same_server", true);
                    return m;
                }).list();
        audit.write(p.employeeId(), null, "ab_peers", "success", ip, "", "ab=" + ab + " count=" + rows.size(), null);
        return Pages.of(rows, current, pageSize);
    }

    @PostMapping("/api/ab/tags/{guid}")
    List<Map<String, Object>> tags(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p,
                                   HttpServletRequest req) {
        String ip = RequestIps.clientIp(req);
        if (guid.equals(personalGuid(p.employeeId()))) {
            audit.write(p.employeeId(), null, "ab_tags", "success", ip, "", "guid=" + guid + " count=0", null);
            return List.of();
        }
        if (!guid.equals(SHARED_GUID)) throw ApiException.notFound("地址簿不存在");
        List<Map<String, Object>> rows = jdbc.sql(
                        "SELECT name, color FROM address_book_tag WHERE profile_guid = :g ORDER BY name")
                .param("g", guid)
                .query((rs, n) -> Map.<String, Object>of("name", rs.getString("name"), "color", rs.getInt("color")))
                .list();
        audit.write(p.employeeId(), null, "ab_tags", "success", ip, "",
                "guid=" + guid + " count=" + rows.size(), null);
        return rows;
    }

    @PostMapping("/api/ab/peer/add/{guid}")
    ResponseEntity<Void> rejectPeerAdd(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    @PutMapping("/api/ab/peer/update/{guid}")
    ResponseEntity<Void> rejectPeerUpdate(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    @DeleteMapping("/api/ab/peer/{guid}")
    ResponseEntity<Void> rejectPeerDelete(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    @PostMapping("/api/ab/tag/add/{guid}")
    ResponseEntity<Void> rejectTagAdd(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    @PutMapping("/api/ab/tag/rename/{guid}")
    ResponseEntity<Void> rejectTagRename(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    @PutMapping("/api/ab/tag/update/{guid}")
    ResponseEntity<Void> rejectTagUpdate(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    @DeleteMapping("/api/ab/tag/{guid}")
    ResponseEntity<Void> rejectTagDelete(@PathVariable String guid, @RequestAttribute("principal") AuthPrincipal p) {
        throw rejectWrite(guid, p);
    }

    private ApiException rejectWrite(String guid, AuthPrincipal p) {
        if (guid.equals(personalGuid(p.employeeId()))) return ApiException.forbidden("个人地址簿未启用");
        return ApiException.forbidden("地址簿为只读");
    }

    static String personalGuid(long employeeId) {
        return "personal-" + employeeId;
    }

    private Object parseInfo(String json) {
        if (json == null || json.isBlank()) return Map.of();
        try {
            Map<?, ?> parsed = mapper.readValue(json, Map.class);
            parsed.remove("password");
            return parsed;
        } catch (Exception e) {
            return Map.of();
        }
    }

    private List<Object> parseTags(String json) {
        if (json == null || json.isBlank()) return List.of();
        try {
            return mapper.readValue(json, new TypeReference<List<Object>>() {});
        } catch (Exception e) {
            return List.of();
        }
    }
}

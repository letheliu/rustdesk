package com.hhjc.api;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class PeersController {
    private final JdbcClient jdbc;

    public PeersController(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @GetMapping("/api/device-group/accessible")
    Map<String, Object> deviceGroups(@RequestParam(defaultValue = "1") int current,
                                     @RequestParam(defaultValue = "100") int pageSize,
                                     @RequestAttribute("principal") AuthPrincipal p) {
        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT DISTINCT d.device_group
                        FROM employee_device ed JOIN device d ON d.id = ed.device_id
                        WHERE ed.employee_id = :e ORDER BY d.device_group
                        """)
                .param("e", p.employeeId())
                .query((rs, n) -> Map.<String, Object>of("name", rs.getString(1)))
                .list();
        return Pages.of(rows, current, pageSize);
    }

    @GetMapping("/api/users")
    Map<String, Object> users(@RequestParam(defaultValue = "1") int current,
                              @RequestParam(defaultValue = "100") int pageSize,
                              @RequestAttribute("principal") AuthPrincipal p) {
        List<UserPayload> rows;
        if (p.admin()) {
            rows = jdbc.sql("""
                            SELECT username, display_name, email, status, is_admin
                            FROM employee WHERE status = 1 ORDER BY username
                            """)
                    .query(this::mapUser).list();
        } else {
            rows = jdbc.sql("""
                            SELECT username, display_name, email, status, is_admin
                            FROM employee WHERE id = :id
                            """)
                    .param("id", p.employeeId()).query(this::mapUser).list();
        }
        return Pages.of(rows, current, pageSize);
    }

    @GetMapping("/api/peers")
    Map<String, Object> peers(@RequestParam(defaultValue = "1") int current,
                              @RequestParam(defaultValue = "100") int pageSize,
                              @RequestAttribute("principal") AuthPrincipal p) {
        List<Map<String, Object>> rows = jdbc.sql("""
                        SELECT d.rustdesk_id, d.hostname, d.platform, d.os_user, d.device_group, d.note
                        FROM employee_device ed JOIN device d ON d.id = ed.device_id
                        WHERE ed.employee_id = :e ORDER BY d.id
                        """)
                .param("e", p.employeeId())
                .query((rs, n) -> {
                    Map<String, Object> info = new LinkedHashMap<>();
                    info.put("username", rs.getString("os_user"));
                    info.put("os", rs.getString("platform"));
                    info.put("device_name", rs.getString("hostname"));
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", rs.getString("rustdesk_id"));
                    m.put("info", info);
                    m.put("status", 1);
                    m.put("user", "");
                    m.put("user_name", "");
                    m.put("device_group_name", rs.getString("device_group"));
                    m.put("note", rs.getString("note"));
                    return m;
                }).list();
        return Pages.of(rows, current, pageSize);
    }

    private UserPayload mapUser(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new UserPayload(rs.getString("username"), rs.getString("display_name"), "",
                rs.getString("email"), "", null, rs.getInt("status"), rs.getBoolean("is_admin"));
    }
}

package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class AuditController {
    private final JdbcClient jdbc;
    private final ObjectMapper mapper;
    private final AuditService audit;

    public AuditController(JdbcClient jdbc, ObjectMapper mapper, AuditService audit) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.audit = audit;
    }

    @PostMapping("/api/audit/conn")
    ResponseEntity<Void> connAudit(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        writeDevice(b, connAction(b), req);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/api/audit/file")
    ResponseEntity<Void> fileAudit(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        writeDevice(b, "file:" + (asInt(b.get("type")) == 1 ? "receive" : "send"), req);
        return ResponseEntity.ok().build();
    }

    @PostMapping("/api/audit/alarm")
    ResponseEntity<Void> alarmAudit(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        writeDevice(b, "alarm:" + asInt(b.get("typ")), req);
        return ResponseEntity.ok().build();
    }

    @GetMapping(value = "/api/audit/conn/active", produces = MediaType.APPLICATION_JSON_VALUE)
    String activeConn(@RequestParam(required = false) String id,
                      @RequestParam(value = "session_id", required = false) String sessionId,
                      @RequestParam(value = "conn_type", required = false) String connType) {
        return "null";
    }

    @PutMapping("/api/audit")
    ResponseEntity<Void> putAudit(@RequestBody(required = false) Map<String, Object> body,
                                  @RequestAttribute("principal") AuthPrincipal p, HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        String guid = Bodies.str(b, "guid");
        String note = Bodies.str(b, "note");
        audit.write(p.employeeId(), null, "conn:note", "success", RequestIps.clientIp(req), "",
                "guid=" + guid + " note=" + note, null);
        return ResponseEntity.ok().build();
    }

    private void writeDevice(Map<String, Object> b, String action, HttpServletRequest req) {
        Long deviceId = DeviceIds.find(jdbc, Bodies.str(b, "id"));
        String nonce = Bodies.str(b, "nonce");
        audit.write(null, deviceId, action, "success", RequestIps.clientIp(req), Bodies.str(b, "uuid"),
                Jsons.write(mapper, b), nonce.isBlank() ? null : nonce);
    }

    private static String connAction(Map<String, Object> b) {
        String action = Bodies.str(b, "action");
        if ("new".equals(action)) return "conn:new";
        if ("close".equals(action)) return "conn:close";
        if (b.containsKey("note")) return "conn:note";
        return "conn:auth";
    }

    private static int asInt(Object v) {
        if (v instanceof Number n) return n.intValue();
        if (v instanceof String s) {
            try {
                return Integer.parseInt(s.trim());
            } catch (NumberFormatException e) {
                return -1;
            }
        }
        return -1;
    }
}

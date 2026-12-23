package com.hhjc.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.regex.Pattern;

@RestController
public class EnrollController {
    static final String SHARED_GUID = "shared-development";
    private static final Pattern DEVICE_ID = Pattern.compile("^\\d{6,12}$");

    private final JdbcClient jdbc;
    private final SecretBox box;
    private final AuditService audit;

    public EnrollController(JdbcClient jdbc, SecretBox box, AuditService audit) {
        this.jdbc = jdbc;
        this.box = box;
        this.audit = audit;
    }

    @PostMapping("/api/enroll")
    Map<String, Object> enroll(@RequestHeader(value = "X-Enroll-Token", required = false) String token,
                               @RequestBody(required = false) Map<String, Object> body,
                               HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        String ip = RequestIps.clientIp(req);
        String deviceId = Bodies.str(b, "id").trim();
        if (token == null || token.isBlank()) {
            audit.write(null, null, "enroll", "failure", ip, "", "reason=no_token id=" + deviceId, null);
            throw ApiException.forbidden("缺少装机令牌");
        }
        String tokenHash = Hashes.sha256Hex(token.trim());
        long active = jdbc.sql("SELECT COUNT(*) FROM enroll_token WHERE token_sha256 = :h AND active")
                .param("h", tokenHash).query(Long.class).single();
        if (active == 0) {
            audit.write(null, null, "enroll", "failure", ip, "", "reason=bad_token id=" + deviceId, null);
            throw ApiException.forbidden("装机令牌无效");
        }
        if (!DEVICE_ID.matcher(deviceId).matches()) {
            audit.write(null, null, "enroll", "failure", ip, "", "reason=bad_id id=" + deviceId, null);
            throw ApiException.badRequest("设备 ID 格式不正确");
        }
        String password = Bodies.str(b, "password");
        if (!Passwords.strong(password, 16)) {
            audit.write(null, null, "enroll", "failure", ip, "", "reason=weak_password id=" + deviceId, null);
            throw ApiException.badRequest("设备密码强度不足");
        }
        String hostname = Bodies.str(b, "hostname").trim();
        Long id = jdbc.sql("""
                        INSERT INTO device(rustdesk_id, hostname) VALUES (:r, :h)
                        ON CONFLICT (rustdesk_id) DO UPDATE SET
                            hostname = COALESCE(NULLIF(EXCLUDED.hostname, ''), device.hostname),
                            enrolled_at = now()
                        RETURNING id
                        """)
                .param("r", deviceId).param("h", hostname)
                .query(Long.class).single();
        jdbc.sql("""
                        INSERT INTO device_credential(device_id, password_ciphertext, key_version, rotated_at)
                        VALUES (:d, :c, 1, now())
                        ON CONFLICT (device_id) DO UPDATE SET
                            password_ciphertext = EXCLUDED.password_ciphertext, key_version = 1, rotated_at = now()
                        """)
                .param("d", id).param("c", box.encrypt(password)).update();
        jdbc.sql("INSERT INTO address_book_peer(profile_guid, device_id) VALUES (:g, :d) ON CONFLICT DO NOTHING")
                .param("g", SHARED_GUID).param("d", id).update();
        jdbc.sql("UPDATE enroll_token SET used_at = now() WHERE token_sha256 = :h")
                .param("h", tokenHash).update();
        audit.write(null, id, "enroll", "success", ip, "", "id=" + deviceId, null);
        return Map.of("ok", true);
    }
}

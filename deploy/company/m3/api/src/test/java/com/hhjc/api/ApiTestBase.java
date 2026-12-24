package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import io.zonky.test.db.postgres.embedded.EmbeddedPostgres;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.Map;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
public abstract class ApiTestBase {

    static final String JWT_SECRET = "test-jwt-secret-0123456789-0123456789-abcdefgh";
    static EmbeddedPostgres PG;
    static Path MASTER_KEY_FILE;

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) throws Exception {
        if (PG == null) {
            PG = EmbeddedPostgres.builder().start();
            MASTER_KEY_FILE = Files.createTempFile("hhjc-master", ".key");
            byte[] key = new byte[32];
            new SecureRandom().nextBytes(key);
            Files.writeString(MASTER_KEY_FILE, Base64.getEncoder().encodeToString(key));
        }
        r.add("spring.datasource.url", () -> PG.getJdbcUrl("postgres", "postgres"));
        r.add("spring.datasource.username", () -> "postgres");
        r.add("spring.datasource.password", () -> "postgres");
        r.add("hhjc.master-key-file", () -> MASTER_KEY_FILE.toString());
        r.add("hhjc.jwt-secret", () -> JWT_SECRET);
        r.add("hhjc.bcrypt-strength", () -> "4");
        r.add("hhjc.alert-webhook", () -> "");
    }

    @Autowired protected MockMvc mvc;
    @Autowired protected JdbcClient jdbc;
    @Autowired protected ObjectMapper mapper;
    @Autowired protected LoginLimiter loginLimiter;
    @Autowired protected AuditRateLimiter auditRateLimiter;
    @Autowired protected SecretBox secretBox;

    @BeforeEach
    void resetDatabase() {
        loginLimiter.reset();
        auditRateLimiter.reset();
        jdbc.sql("DELETE FROM revoked_token").update();
        jdbc.sql("DELETE FROM audit_log").update();
        jdbc.sql("DELETE FROM heartbeat").update();
        jdbc.sql("DELETE FROM device_disconnect").update();
        jdbc.sql("DELETE FROM device_strategy").update();
        jdbc.sql("DELETE FROM address_book_peer").update();
        jdbc.sql("DELETE FROM address_book_tag").update();
        jdbc.sql("DELETE FROM employee_device").update();
        jdbc.sql("DELETE FROM device_credential").update();
        jdbc.sql("DELETE FROM device").update();
        jdbc.sql("DELETE FROM employee").update();
        jdbc.sql("DELETE FROM enroll_token").update();
    }

    protected long createEmployee(String username, String password, boolean admin, String displayName) {
        String hash = new BCryptPasswordEncoder(4).encode(password);
        jdbc.sql("INSERT INTO employee(username, password_hash, display_name, is_admin) VALUES (:u,:h,:d,:a)")
                .param("u", username).param("h", hash).param("d", displayName).param("a", admin).update();
        return jdbc.sql("SELECT id FROM employee WHERE username = :u").param("u", username).query(Long.class).single();
    }

    protected long createDevice(String rustdeskId, String hostname, String platform, String osUser, String group) {
        jdbc.sql("""
                INSERT INTO device(rustdesk_id, hostname, platform, os_user, device_group)
                VALUES (:r,:h,:p,:u,:g)
                """)
                .param("r", rustdeskId).param("h", hostname).param("p", platform).param("u", osUser).param("g", group)
                .update();
        return jdbc.sql("SELECT id FROM device WHERE rustdesk_id = :r").param("r", rustdeskId).query(Long.class).single();
    }

    protected void grant(long employeeId, long deviceId) {
        jdbc.sql("INSERT INTO employee_device(employee_id, device_id) VALUES (:e,:d) ON CONFLICT DO NOTHING")
                .param("e", employeeId).param("d", deviceId).update();
    }

    protected void putCredential(long deviceId, String plainPassword) {
        jdbc.sql("INSERT INTO device_credential(device_id, password_ciphertext) VALUES (:d,:c)")
                .param("d", deviceId).param("c", secretBox.encrypt(plainPassword)).update();
    }

    protected String loginToken(String username, String password, String ip) throws Exception {
        MvcResult r = mvc.perform(post("/api/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .header("X-Real-IP", ip)
                        .content(mapper.writeValueAsString(Map.of("username", username, "password", password))))
                .andExpect(status().isOk()).andReturn();
        return mapper.readTree(r.getResponse().getContentAsString()).get("access_token").asText();
    }

    protected String bearer(String token) {
        return "Bearer " + token;
    }
}

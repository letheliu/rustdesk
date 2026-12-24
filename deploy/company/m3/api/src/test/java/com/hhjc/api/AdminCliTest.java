package com.hhjc.api;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;

import javax.sql.DataSource;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class AdminCliTest extends ApiTestBase {

    static final String PW = "Str0ng-Pass!word";
    static final String DEV_PW = "Dev-Pass!word-1234";

    @Autowired DataSource dataSource;

    ByteArrayOutputStream buf;
    PrintStream out;

    @BeforeEach
    void initOut() {
        buf = new ByteArrayOutputStream();
        out = new PrintStream(buf, true, StandardCharsets.UTF_8);
    }

    int admin(String... args) throws Exception {
        String[] full = new String[args.length + 1];
        full[0] = "admin";
        System.arraycopy(args, 0, full, 1, args.length);
        try (Connection conn = dataSource.getConnection()) {
            return AdminCli.run(full, new ByteArrayInputStream(new byte[0]), out, conn);
        }
    }

    String output() {
        return buf.toString(StandardCharsets.UTF_8);
    }

    String enrollBody(String password) {
        return "{\"id\":\"100111222\",\"hostname\":\"dev-1\",\"password\":\"" + password + "\"}";
    }

    @Test
    void createdEmployeeCanLogin() throws Exception {
        assertEquals(0, admin("create-employee", "alice", "--password", PW, "--display-name", "Alice"));
        assertTrue(output().contains("created employee alice"));
        assertNotEquals("", loginToken("alice", PW, "10.9.0.1"));
    }

    @Test
    void resetPasswordClearsLockout() throws Exception {
        assertEquals(0, admin("create-employee", "alice", "--password", PW));
        jdbc.sql("UPDATE employee SET failed_attempts = 10, locked_until = now() + interval '1 hour'").update();
        String newPw = "New-Str0ng!Pass1";
        assertEquals(0, admin("reset-password", "alice", "--password", newPw));
        assertTrue(output().contains("password reset for alice"));
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM employee WHERE failed_attempts <> 0 OR locked_until IS NOT NULL")
                .query(Long.class).single());
        assertNotEquals("", loginToken("alice", newPw, "10.9.0.2"));
    }

    @Test
    void enrollTokenFromCliIsAcceptedByEnroll() throws Exception {
        assertEquals(0, admin("create-enroll-token", "--label", "batch-1"));
        String printed = output().trim();
        assertTrue(printed.startsWith("token="), "unexpected output: " + printed);
        String token = printed.substring("token=".length());
        assertTrue(token.length() >= 32);

        mvc.perform(post("/api/enroll").header("X-Enroll-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(enrollBody(DEV_PW)))
                .andExpect(status().isOk());

        assertEquals(Hashes.sha256Hex(token), jdbc.sql("SELECT token_sha256 FROM enroll_token")
                .query(String.class).single());
        assertTrue(jdbc.sql("SELECT active FROM enroll_token").query(Boolean.class).single());
    }

    @Test
    void revokedEnrollTokenIsRejected() throws Exception {
        assertEquals(0, admin("create-enroll-token", "--label", "batch-1"));
        String token = output().trim().substring("token=".length());
        buf.reset();
        assertEquals(0, admin("revoke-enroll-tokens"));
        assertTrue(output().contains("revoked 1"));
        mvc.perform(post("/api/enroll").header("X-Enroll-Token", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(enrollBody(DEV_PW)))
                .andExpect(status().isForbidden());
    }

    @Test
    void grantListAndRevokeDeviceAccess() throws Exception {
        assertEquals(0, admin("create-employee", "alice", "--password", PW));
        createDevice("100111222", "dev-1", "Windows 11", "devuser", "开发机");
        buf.reset();
        assertEquals(0, admin("grant", "alice", "100111222"));
        assertTrue(output().contains("granted alice -> 100111222"));
        buf.reset();
        assertEquals(0, admin("list-devices", "alice"));
        assertTrue(output().contains("id=100111222"));
        assertTrue(output().contains("group=开发机"));
        buf.reset();
        assertEquals(0, admin("revoke", "alice", "100111222"));
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM employee_device").query(Long.class).single());
    }

    @Test
    void unknownCommandExitsNonZero() throws Exception {
        assertEquals(2, admin("nope"));
        assertFalse(output().isEmpty());
    }

    @Test
    void bareAdminPrintsUsageWithoutDatabase() throws Exception {
        int code = AdminCli.run(new String[]{"admin"}, new ByteArrayInputStream(new byte[0]), out);
        assertEquals(2, code);
        assertTrue(output().contains("usage: hhjc-api admin <command>"));
        assertFalse(output().contains("error:"));
    }

    @Test
    void unknownCommandBeforeDatabaseExitsTwo() throws Exception {
        int code = AdminCli.run(new String[]{"admin", "nope"}, new ByteArrayInputStream(new byte[0]), out);
        assertEquals(2, code);
        assertTrue(output().contains("error: unknown command nope"));
        assertTrue(output().contains("usage: hhjc-api admin <command>"));
    }

    @Test
    void setStrategyReplacesOptionsAndRejectsBlockedOptions() throws Exception {
        long deviceId = createDevice("100111222", "dev-1", "Windows 11", "devuser", "开发机");
        assertEquals(0, admin("set-strategy", "100111222", "enable-audio=N", "enable-clipboard=Y"));
        assertTrue(output().contains("strategy set for 100111222 (2 options)"));
        String json = jdbc.sql("SELECT config_options_json FROM device_strategy WHERE device_id = :d")
                .param("d", deviceId).query(String.class).single();
        assertTrue(json.contains("\"enable-audio\":\"N\""));
        assertTrue(json.contains("\"enable-clipboard\":\"Y\""));
        assertEquals(1L, jdbc.sql("""
                SELECT COUNT(*) FROM audit_log
                WHERE action = 'strategy' AND result = 'success' AND detail = 'set keys=enable-audio,enable-clipboard'
                """).query(Long.class).single());
        long firstModified = jdbc.sql("SELECT modified_at FROM device_strategy WHERE device_id = :d")
                .param("d", deviceId).query(Long.class).single();

        buf.reset();
        assertEquals(0, admin("set-strategy", "100111222", "enable-audio=Y"));
        String replaced = jdbc.sql("SELECT config_options_json FROM device_strategy WHERE device_id = :d")
                .param("d", deviceId).query(String.class).single();
        assertTrue(replaced.contains("\"enable-audio\":\"Y\""));
        assertFalse(replaced.contains("enable-clipboard"));
        long secondModified = jdbc.sql("SELECT modified_at FROM device_strategy WHERE device_id = :d")
                .param("d", deviceId).query(Long.class).single();
        assertTrue(secondModified > firstModified);

        buf.reset();
        assertEquals(2, admin("set-strategy", "100111222", "key=abc"));
        assertTrue(output().contains("option is blocked by client: key"));
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM device_strategy").query(Long.class).single());

        buf.reset();
        assertEquals(1, admin("set-strategy", "999888777", "enable-audio=N"));
        assertTrue(output().contains("error: no such device: 999888777"));
    }

    @Test
    void clearStrategyRemovesRowAndWritesClearedAudit() throws Exception {
        createDevice("100111222", "dev-1", "Windows 11", "devuser", "开发机");
        assertEquals(0, admin("set-strategy", "100111222", "enable-audio=N"));
        buf.reset();
        assertEquals(0, admin("clear-strategy", "100111222"));
        assertTrue(output().contains("strategy cleared for 100111222"));
        assertEquals(0L, jdbc.sql("SELECT COUNT(*) FROM device_strategy").query(Long.class).single());
        assertEquals(1L, jdbc.sql("""
                SELECT COUNT(*) FROM audit_log WHERE action = 'strategy' AND result = 'cleared' AND detail = 'cleared'
                """).query(Long.class).single());
    }

    @Test
    void disconnectQueuesExplicitOrHeartbeatConnIds() throws Exception {
        long deviceId = createDevice("100111222", "dev-1", "Windows 11", "devuser", "开发机");

        assertEquals(0, admin("disconnect", "100111222", "7"));
        assertTrue(output().contains("disconnect queued for 100111222 conns=7"));

        jdbc.sql("INSERT INTO heartbeat(device_id, last_seen_at, conns, conn_ids_json) VALUES (:d, now(), 2, '[101,102]')")
                .param("d", deviceId).update();
        buf.reset();
        assertEquals(0, admin("disconnect", "100111222"));
        assertTrue(output().contains("disconnect queued for 100111222 conns=101,102"));
        assertEquals(3L, jdbc.sql("SELECT COUNT(*) FROM device_disconnect").query(Long.class).single());

        jdbc.sql("UPDATE heartbeat SET conn_ids_json = '[]' WHERE device_id = :d").param("d", deviceId).update();
        buf.reset();
        assertEquals(1, admin("disconnect", "100111222"));
        assertTrue(output().contains("no active connections"));

        buf.reset();
        assertEquals(2, admin("disconnect", "100111222", "abc"));
        assertTrue(output().contains("invalid conn-id: abc"));
    }

    @Test
    void pruneAuditDeletesOldAuditRowsAndExpiredTokens() throws Exception {
        jdbc.sql("""
                INSERT INTO audit_log(action, result, started_at)
                VALUES ('old', 'success', now() - interval '181 days'), ('new', 'success', now())
                """).update();
        jdbc.sql("""
                INSERT INTO revoked_token(jti, expires_at)
                VALUES ('old-jti', now() - interval '1 hour'), ('new-jti', now() + interval '1 hour')
                """).update();

        assertEquals(0, admin("prune-audit"));
        assertTrue(output().contains("pruned audit_log=1 revoked_token=1"));
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM audit_log").query(Long.class).single());
        assertEquals(1L, jdbc.sql("SELECT COUNT(*) FROM revoked_token").query(Long.class).single());

        buf.reset();
        assertEquals(0, admin("prune-audit", "--days", "365"));
        assertTrue(output().contains("pruned audit_log=0"));

        buf.reset();
        assertEquals(2, admin("prune-audit", "--days", "0"));
        assertTrue(output().contains("error: --days must be a positive integer"));
    }
}

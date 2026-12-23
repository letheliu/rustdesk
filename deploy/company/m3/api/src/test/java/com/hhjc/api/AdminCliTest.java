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
}

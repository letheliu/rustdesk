package com.hhjc.api;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

import static org.junit.jupiter.api.Assertions.*;

class CryptoTest extends ApiTestBase {

    @Autowired JwtService jwt;
    @Autowired SecretBox box;

    @Test
    void jwtRoundTrip() {
        String token = jwt.issue(7L, "alice", true);
        JwtService.Claims c = jwt.verify(token);
        assertEquals(7L, c.employeeId());
        assertEquals("alice", c.username());
        assertTrue(c.admin());
        assertFalse(c.jti().isBlank());
    }

    @Test
    void jwtRejectsTamperedPayload() {
        String token = jwt.issue(7L, "alice", false);
        String[] parts = token.split("\\.");
        parts[1] = parts[1].substring(0, parts[1].length() - 1) + (parts[1].endsWith("A") ? "B" : "A");
        String tampered = parts[0] + "." + parts[1] + "." + parts[2];
        ApiException e = assertThrows(ApiException.class, () -> jwt.verify(tampered));
        assertEquals(401, e.status().value());
    }

    @Test
    void jwtRejectsExpiredAndWrongSecret() {
        JwtService expired = new JwtService(new ObjectMapper(), JWT_SECRET, 0);
        assertThrows(ApiException.class, () -> expired.verify(expired.issue(7L, "alice", false)));
        JwtService other = new JwtService(new ObjectMapper(), "another-secret-0123456789-0123456789-zzzz", 12);
        assertThrows(ApiException.class, () -> other.verify(jwt.issue(7L, "alice", false)));
    }

    @Test
    void secretBoxRoundTripUsesRandomNonce() {
        String a = box.encrypt("Dev-Pass!word-1234");
        String b = box.encrypt("Dev-Pass!word-1234");
        assertNotEquals(a, b);
        assertFalse(a.contains("Dev-Pass"));
        assertEquals("Dev-Pass!word-1234", box.decrypt(a));
    }

    @Test
    void helperUtilities() {
        assertTrue(Passwords.strong("Str0ng-Pass!word", 12));
        assertFalse(Passwords.strong("weakpassword", 12));
        assertFalse(Passwords.strong("Abcd1234!efgh", 16));
        assertEquals(64, Hashes.sha256Hex("x").length());
        var page = Pages.of(java.util.List.of(1, 2, 3), 1, 2);
        assertEquals(3, page.get("total"));
        assertEquals(2, ((java.util.List<?>) page.get("data")).size());
    }
}

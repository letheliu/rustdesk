package com.hhjc.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Service
public class JwtService {
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private static final Base64.Decoder B64D = Base64.getUrlDecoder();

    private final byte[] key;
    private final long ttlSeconds;
    private final ObjectMapper mapper;

    public JwtService(ObjectMapper mapper,
                      @Value("${hhjc.jwt-secret}") String secret,
                      @Value("${hhjc.token-ttl-hours:12}") long ttlHours) {
        if (secret == null || secret.isBlank()) throw new IllegalStateException("HHJC_JWT_SECRET is required");
        this.key = secret.getBytes(StandardCharsets.UTF_8);
        if (this.key.length < 32) throw new IllegalStateException("HHJC_JWT_SECRET must be at least 32 bytes");
        this.ttlSeconds = ttlHours * 3600;
        this.mapper = mapper;
    }

    public String issue(long employeeId, String username, boolean admin) {
        long now = Instant.now().getEpochSecond();
        Map<String, Object> claims = new LinkedHashMap<>();
        claims.put("sub", Long.toString(employeeId));
        claims.put("uname", username);
        claims.put("adm", admin);
        claims.put("jti", UUID.randomUUID().toString());
        claims.put("iat", now);
        claims.put("exp", now + ttlSeconds);
        try {
            String head = B64.encodeToString("{\"alg\":\"HS256\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8));
            String body = B64.encodeToString(mapper.writeValueAsBytes(claims));
            String sig = B64.encodeToString(sign(head + "." + body));
            return head + "." + body + "." + sig;
        } catch (Exception e) {
            throw new IllegalStateException("jwt issue failed", e);
        }
    }

    public Claims verify(String token) {
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) throw new IllegalArgumentException();
            byte[] expected = sign(parts[0] + "." + parts[1]);
            byte[] given = B64D.decode(parts[2]);
            if (!MessageDigest.isEqual(expected, given)) throw new IllegalArgumentException();
            JsonNode json = mapper.readTree(B64D.decode(parts[1]));
            long exp = json.path("exp").asLong(0);
            if (exp <= Instant.now().getEpochSecond()) throw new IllegalArgumentException();
            return new Claims(Long.parseLong(json.path("sub").asText()), json.path("uname").asText(),
                    json.path("adm").asBoolean(false), json.path("jti").asText(), Instant.ofEpochSecond(exp));
        } catch (Exception e) {
            throw ApiException.unauthorized("登录已过期，请重新登录");
        }
    }

    private byte[] sign(String data) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        mac.init(new SecretKeySpec(key, "HmacSHA256"));
        return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
    }

    public record Claims(long employeeId, String username, boolean admin, String jti, Instant expiresAt) {}
}

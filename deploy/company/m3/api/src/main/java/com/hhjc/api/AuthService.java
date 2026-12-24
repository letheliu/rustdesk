package com.hhjc.api;

import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Map;

@Service
public class AuthService {
    private final JdbcClient jdbc;
    private final PasswordEncoder encoder;
    private final JwtService jwt;
    private final LoginLimiter limiter;
    private final AuditService audit;
    private final AlertService alerts;

    public AuthService(JdbcClient jdbc, PasswordEncoder encoder, JwtService jwt,
                       LoginLimiter limiter, AuditService audit, AlertService alerts) {
        this.jdbc = jdbc;
        this.encoder = encoder;
        this.jwt = jwt;
        this.limiter = limiter;
        this.audit = audit;
        this.alerts = alerts;
    }

    public record Employee(long id, String username, String passwordHash, String displayName, String email,
                           int status, boolean admin, int failedAttempts,
                           OffsetDateTime lockedUntil, OffsetDateTime lastFailedAt) {}
    public record LoginResult(String token, UserPayload user) {}

    public LoginResult login(Map<String, Object> body, String deviceId, String uuid, String ip) {
        String username = Bodies.str(body, "username").trim();
        String password = Bodies.str(body, "password");
        if (username.isEmpty() || password.isEmpty()) throw ApiException.badRequest("请输入账号和密码");
        if (!limiter.allow(ip)) {
            audit.write(null, null, "login", "rate_limited", ip, "", "username=" + username, null);
            alerts.alert("login-rate:" + ip, "登录尝试过于频繁 ip=" + ip + " username=" + username);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "尝试过于频繁，请 1 分钟后再试");
        }
        Employee emp = findByUsername(username);
        OffsetDateTime now = OffsetDateTime.now(ZoneOffset.UTC);
        if (emp != null && emp.lockedUntil() != null && emp.lockedUntil().isAfter(now)) {
            long minutes = Math.max(1, Duration.between(now, emp.lockedUntil()).toMinutes() + 1);
            audit.write(emp.id(), null, "login", "locked", ip, "", "username=" + username, null);
            throw new ApiException(HttpStatus.LOCKED, "账号已锁定，请 " + minutes + " 分钟后重试");
        }
        if (emp == null || !encoder.matches(password, emp.passwordHash())) {
            boolean locked = emp != null && emp.status() == 1 && registerFailure(emp, now);
            if (locked) {
                alerts.alert("login-locked:" + username,
                        "账号 " + username + " 因连续登录失败被锁定 15 分钟 ip=" + ip);
            }
            audit.write(emp == null ? null : emp.id(), null, "login", "failure", ip, "",
                    "username=" + username, null);
            throw ApiException.unauthorized("账号或密码错误");
        }
        if (emp.status() != 1) {
            audit.write(emp.id(), null, "login", "disabled", ip, "", "username=" + username, null);
            throw ApiException.forbidden("账号已禁用");
        }
        jdbc.sql("UPDATE employee SET failed_attempts = 0, locked_until = NULL WHERE id = :id")
                .param("id", emp.id()).update();
        String clientId = deviceId.isEmpty() ? uuid : deviceId;
        audit.write(emp.id(), null, "login", "success", ip, clientId, "username=" + username, null);
        return new LoginResult(jwt.issue(emp.id(), emp.username(), emp.admin()), toPayload(emp));
    }

    public UserPayload userPayload(long employeeId) {
        return toPayload(requireActive(employeeId));
    }

    public Employee requireActive(long employeeId) {
        Employee emp = findById(employeeId);
        if (emp == null || emp.status() != 1) throw ApiException.unauthorized("登录已过期，请重新登录");
        return emp;
    }

    public void logout(AuthPrincipal principal) {
        jdbc.sql("INSERT INTO revoked_token(jti, expires_at) VALUES (:j, :e) ON CONFLICT (jti) DO NOTHING")
                .param("j", principal.jti())
                .param("e", OffsetDateTime.ofInstant(principal.expiresAt(), ZoneOffset.UTC))
                .update();
    }

    public boolean isRevoked(String jti) {
        return jdbc.sql("SELECT COUNT(*) FROM revoked_token WHERE jti = :j").param("j", jti)
                .query(Long.class).single() > 0;
    }

    private boolean registerFailure(Employee emp, OffsetDateTime now) {
        int attempts = 1;
        boolean locked = false;
        if (emp.lastFailedAt() != null && Duration.between(emp.lastFailedAt(), now).toMinutes() < 15) {
            attempts = emp.failedAttempts() + 1;
        }
        OffsetDateTime lockedUntil = null;
        if (attempts >= 10) {
            lockedUntil = now.plus(15, ChronoUnit.MINUTES);
            attempts = 0;
            locked = true;
        }
        jdbc.sql("""
                UPDATE employee
                SET failed_attempts = :a, locked_until = CAST(:l AS TIMESTAMPTZ), last_failed_at = :f
                WHERE id = :id
                """)
                .param("a", attempts).param("l", lockedUntil).param("f", now).param("id", emp.id())
                .update();
        return locked;
    }

    private Employee findByUsername(String username) {
        return jdbc.sql("""
                SELECT id, username, password_hash, display_name, email, status, is_admin,
                       failed_attempts, locked_until, last_failed_at
                FROM employee WHERE username = :u
                """).param("u", username).query(this::mapEmployee).optional().orElse(null);
    }

    private Employee findById(long id) {
        return jdbc.sql("""
                SELECT id, username, password_hash, display_name, email, status, is_admin,
                       failed_attempts, locked_until, last_failed_at
                FROM employee WHERE id = :id
                """).param("id", id).query(this::mapEmployee).optional().orElse(null);
    }

    private Employee mapEmployee(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        return new Employee(
                rs.getLong("id"), rs.getString("username"), rs.getString("password_hash"),
                rs.getString("display_name"), rs.getString("email"),
                rs.getInt("status"), rs.getBoolean("is_admin"), rs.getInt("failed_attempts"),
                rs.getObject("locked_until", OffsetDateTime.class),
                rs.getObject("last_failed_at", OffsetDateTime.class));
    }

    private UserPayload toPayload(Employee e) {
        return new UserPayload(e.username(), e.displayName(), "", e.email(), "", null, e.status(), e.admin());
    }
}

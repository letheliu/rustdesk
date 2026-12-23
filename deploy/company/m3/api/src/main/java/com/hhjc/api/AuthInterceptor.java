package com.hhjc.api;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.stereotype.Component;
import org.springframework.web.servlet.HandlerInterceptor;

import java.util.Set;

@Component
public class AuthInterceptor implements HandlerInterceptor {
    private static final Set<String> PUBLIC = Set.of(
            "/api/login", "/api/login-options", "/api/ping", "/api/enroll",
            "/api/heartbeat", "/api/sysinfo", "/api/sysinfo_ver",
            "/api/audit/conn", "/api/audit/file", "/api/audit/alarm");

    private final JwtService jwt;
    private final AuthService authService;

    public AuthInterceptor(JwtService jwt, AuthService authService) {
        this.jwt = jwt;
        this.authService = authService;
    }

    @Override
    public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
        String path = request.getRequestURI();
        if (!path.startsWith("/api/") || PUBLIC.contains(path)) return true;
        String header = request.getHeader("Authorization");
        if (header == null || !header.startsWith("Bearer ")) throw ApiException.unauthorized("请先登录");
        JwtService.Claims claims = jwt.verify(header.substring(7).trim());
        if (authService.isRevoked(claims.jti())) throw ApiException.unauthorized("登录已过期，请重新登录");
        AuthService.Employee emp = authService.requireActive(claims.employeeId());
        request.setAttribute("principal",
                new AuthPrincipal(emp.id(), emp.username(), emp.admin(), claims.jti(), claims.expiresAt()));
        return true;
    }
}

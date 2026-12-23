package com.hhjc.api;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestAttribute;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
public class AuthController {
    private final AuthService authService;

    public AuthController(AuthService authService) {
        this.authService = authService;
    }

    @PostMapping("/api/login")
    Map<String, Object> login(@RequestBody(required = false) Map<String, Object> body, HttpServletRequest req) {
        Map<String, Object> b = body == null ? Map.of() : body;
        AuthService.LoginResult result = authService.login(b, Bodies.str(b, "id"), Bodies.str(b, "uuid"),
                RequestIps.clientIp(req));
        Map<String, Object> resp = new LinkedHashMap<>();
        resp.put("type", "access_token");
        resp.put("access_token", result.token());
        resp.put("user", result.user());
        return resp;
    }

    @PostMapping("/api/currentUser")
    UserPayload currentUser(@RequestAttribute("principal") AuthPrincipal principal) {
        return authService.userPayload(principal.employeeId());
    }

    @PostMapping("/api/logout")
    ResponseEntity<Void> logout(@RequestAttribute("principal") AuthPrincipal principal) {
        authService.logout(principal);
        return ResponseEntity.ok().build();
    }

    @GetMapping("/api/login-options")
    List<String> loginOptions() {
        return List.of();
    }
}

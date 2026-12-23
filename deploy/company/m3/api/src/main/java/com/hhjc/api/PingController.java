package com.hhjc.api;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
public class PingController {
    @GetMapping("/api/ping")
    Map<String, Object> ping() {
        return Map.of("ok", true);
    }
}

package com.hhjc.api;

import java.time.Instant;

public record AuthPrincipal(long employeeId, String username, boolean admin, String jti, Instant expiresAt) {
}

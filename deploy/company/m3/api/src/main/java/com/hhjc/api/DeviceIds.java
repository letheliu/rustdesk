package com.hhjc.api;

import org.springframework.jdbc.core.simple.JdbcClient;

public final class DeviceIds {
    private DeviceIds() {}

    public static Long find(JdbcClient jdbc, String rustdeskId) {
        if (rustdeskId == null || rustdeskId.isBlank()) return null;
        return jdbc.sql("SELECT id FROM device WHERE rustdesk_id = :r").param("r", rustdeskId)
                .query(Long.class).optional().orElse(null);
    }
}

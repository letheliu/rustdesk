package com.hhjc.api;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

@Service
public class AuditService {
    private static final int MAX_DETAIL = 4096;
    private final JdbcClient jdbc;

    public AuditService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void write(Long employeeId, Long deviceId, String action, String result,
                      String srcIp, String clientId, String detail, String nonce) {
        jdbc.sql("""
                INSERT INTO audit_log(employee_id, device_id, action, result, src_ip, client_id, detail, nonce)
                VALUES (CAST(:e AS BIGINT), CAST(:d AS BIGINT), :a, :r, :ip, :c, :detail, :nonce)
                ON CONFLICT (nonce) DO NOTHING
                """)
                .param("e", employeeId).param("d", deviceId)
                .param("a", action).param("r", result)
                .param("ip", srcIp == null ? "" : srcIp)
                .param("c", clientId == null ? "" : clientId)
                .param("detail", detail == null ? "" : (detail.length() > MAX_DETAIL ? detail.substring(0, MAX_DETAIL) : detail))
                .param("nonce", nonce)
                .update();
    }
}

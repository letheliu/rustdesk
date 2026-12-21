# M1 连通性实测报告

- 测试日期：2026-12-21
- 服务器域名 / 公网 IP：desk.zoomer.top / 39.101.76.180
- 被控机 ID：389907836
- 场景 1（外网热点 → 内网）：直连（relay_conns=0），建立耗时约 1–2 秒
- 场景 2（内网 → 内网）：直连（relay_conns=0），建立耗时约 1–2 秒
- 加密验证：`fall back to non-secure` 匹配 0 行
- 中继带宽：强制中继会话 rx 22 KB/s、tx 25 KB/s（采样最大值）
- 中继连接数：2
- 公司出口 UDP 21116：已放行
- 公司网络 IPv6：无
- 结论：2 次连接中 2 次直连（100%）；强制中继会话正常（relay_conns=2，三次采样 rx 20–22 / tx 22–25 KB/s）。M2 的 custom.txt 保持 enable-udp-punch=Y，暂不开 enable-ipv6-punch

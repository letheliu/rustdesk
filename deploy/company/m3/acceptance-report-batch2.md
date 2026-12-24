# M3 API 服务（批次 2）验收报告

- 日期：2026-12-25
- 环境：gen（`https://desk.zoomer.top`）
- 分支/提交：`company/m3-api-b2` @ `11b10fd9c`；实现提交 Task 1 `b39c7bf`、Task 2 `970f0cb`、Task 3 `ed205ca`、Task 4 `fdfbf6f`+`eeba202`、Task 5 `44ee68d`、Task 6 `ad4aaed`、Task 7 `322be7a`、Task 8 `11b10fd`（基线 `ddf5fe0`）；验收报告提交为本次提交
- 构建产物：`hhjc-api.jar` SHA-256 `467a3116df1c3aaa7923835d2b23c41e3138dab0e8157a69e0d2a79efb09a3d0`
- 测试：`mvn -q test` 全绿（`77/77`；批次 1 为 56）

## 验收项

| 项 | 结果 | 证据 |
|---|---|---|
| Flyway V2 迁移 | 通过 | `flyway_schema_history` 输出 `1:true`、`2:true`（版本:success 列表） |
| 心跳策略下发 | 通过 | 占位设备 `000000001`：`admin set-strategy 000000001 enable-audio=N` 输出 `strategy set for 000000001 (1 options)`，心跳返回 `strategy.config_options={'enable-audio':'N'}` + `modified_at`（`1798129445639`）；带相同 `modified_at` 再跳返回 `{}` |
| 心跳断连指令 | 通过 | `admin disconnect 000000001`（无 conn-id）输出 `disconnect queued for 000000001 conns=101,102`；心跳返回 `disconnect:[101,102]`；再跳 `{}`；`audit_log` 有 `disconnect/success detail=conn_ids=101,102` |
| 策略变更审计 | 通过 | `audit_log` 有 `strategy/success detail=set keys=enable-audio` 与 `strategy/cleared` |
| 审计限速 | 通过 | 临时 `HHJC_AUDIT_RATE_PER_MIN=2` 重启后同一 `X-Real-IP` 连续 3 次 `/api/audit/conn`：`200/200/429`，第 3 次 body `{"error":"请求过于频繁，请稍后再试"}`；恢复 `.env` 后 `grep -c` 为 0 |
| 备份留存清理 | 通过 | `systemctl start hhjc-backup-db.service` 输出 `pruned audit_log=0 revoked_token=0`；新备份 `hhjc-db-20261225-002505.sql.gz` 与 `.sha256` 校验通过（`OK`） |
| SEC-16 告警演练 | 通过 | 临时 `HHJC_ALERT_WEBHOOK=http://127.0.0.1:18099/alert` + `HHJC_WORK_HOURS_START/END=00:00` 重启后触发登录限流（5×401→429）、alarm（200）、非工作时间 conn:new（200）；接收端收到 3 行 `{"text":"hhjc-api: ..."}`（文本见下）；同 key 重复 alarm 返回 200 且未新增行（5 分钟去重，日志仍 3 行）；恢复 `.env` 后 `alert_len=0` |
| 地址簿读取审计 | 通过 | 测试 `AbTest#addressBookReadsAreAudited` 断言 `ab_profiles`/`ab_tags`/`ab_peers`/`ab_personal` 各 1 行；批次 1 人工回归路径不受影响 |
| 服务与单元 | 通过 | 4 单元 `hhjc-api`、`hhjc-backup-db.timer`、`rustdesk-backup.timer`、`rustdesk-monitor.timer` 均 active；`/api/ping` `{"ok":true}` |

演练收到的 3 条告警文本（测试数据）：
```
{"text":"hhjc-api: 登录尝试过于频繁 ip=10.99.99.99 username=drilluser"}
{"text":"hhjc-api: 设备告警 device=000000001 typ=1 info={\"drill\":true}"}
{"text":"hhjc-api: 非工作时间连接 device=000000001 src_ip=10.99.99.99"}
```

## 清理与恢复

- 占位设备 `000000001` 已删除（`device`/`device_strategy`/`device_disconnect` 计数 0）；关联验收审计行已清理（`DELETE 3`）；演练审计行已清理（`DELETE 9`）；`audit_log` 剩余 `9` 行（演练前 `9`）。
- gen 上 `/opt/rustdesk/deploy/company/m3/.env` 恢复原状：`HHJC_ALERT_WEBHOOK` 解析后长度 0，无临时 `HHJC_WORK_HOURS_*` / `HHJC_AUDIT_RATE_PER_MIN` 键。
- staging `~/hhjc-m3-b2` 已删除；临时接收端进程与 `/tmp/hhjc-alert-*` 已清理。
- `~/hhjc-m3`、`~/hhjc-m3-fix` 等历史 staging 此前已清理。

## 已知限制

- SEC-17 出口 IP 限源未启用：`nginx/hhjc-api.conf` 的 `allow/deny` 仍为注释（等待公司出口 IP 段清单）；设备侧端点仍无鉴权。
- 心跳策略/断连依赖设备下次心跳；`clear-strategy` 不回滚客户端已应用选项；审计限速为单机内存计数；告警按 key 5 分钟去重且当前生产 `HHJC_ALERT_WEBHOOK` 为空（演练后已恢复为空）。

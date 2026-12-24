# M3 API 服务（批次 1）验收报告

- 日期：2026-12-24
- 环境：gen（`https://desk.zoomer.top`）、本机验收机（Windows x64，主机名略）
- 安装包：`rustdesk-1.5.5-x86_64.msi`（Actions run `51131967977`，head `13fa3a7bc`），SHA-256 `5e4feb5422a930c43acaf98b56602ca906a068e3a8cb2f25ca637c2c2c346ed8`（26,801,870 字节）
- 版本：分支 `company/m3-api`，提交 `b20fec0a1`

## 验收项

| 项 | 结果 | 证据 |
|---|---|---|
| hhjc-api 仅监听 127.0.0.1:8080，经 Nginx 可达 | 通过 | `GET https://desk.zoomer.top/api/ping` → `200 {"ok":true}`；`ss -ltnp` 仅 `[::ffff:127.0.0.1]:8080`（java），无 `0.0.0.0:8080` / `*:8080` |
| PostgreSQL 独立容器只监听 127.0.0.1:5433 | 通过 | `docker ps`：`pg-hhjc 127.0.0.1:5433->5432/tcp`；M1 容器 `postgresql_zoomer`（5432）、`pg-cluster-standby`（5436）、`hbbs`/`hbbr`/`frps` 仍在运行；四个 systemd 单元（`hhjc-api`、`hhjc-backup-db.timer`、`rustdesk-backup.timer`、`rustdesk-monitor.timer`）均 `active` |
| 员工登录 + JWT + 审计 | 通过 | `POST /api/login`（`alice`）200，`type=access_token`，`user.name=alice`，`is_admin=false`，`access_token` 长度 239；`audit_log` 有 `login/success`（id 5，`2026-12-23 23:27:54 UTC`） |
| 未带 Bearer 一律 401（登录态语义） | 通过 | `POST /api/currentUser`、`GET /api/audit/conn/active` 均 `401 {"error":"请先登录"}` |
| 共享地址簿只读 + per-peer 密码下发 + 审计 | 通过 | `POST /api/ab/shared/profiles` → `guid=shared-development`、`name=开发机`、`rule=1`、`info={}`（无 `password` 属性）；`POST /api/ab/peers?...&ab=shared-development` → `total=1`，`data[0].id=<已删除设备ID>`，`password` 长度 24；`audit_log` `password_issued`=1（`detail=ab=shared-development`）、`ab_peers`=1（`detail=ab=shared-development count=1`） |
| M2 脚本真实 `POST /api/enroll` 入库 | 通过 | 装机脚本 exit 0，末行 `OK: device id <已删除设备ID> enrolled; result written to C:\ProgramData\HHJC\enroll-result.json`；`device` 行：id=1、`rustdesk_id=<已删除设备ID>`、`hostname=<验收机主机名>`、`device_group=开发机`、`enrolled=t`、`enrolled_at=2026-12-23 23:27:30.21919+00`；`device_credential` 行：`device_id=1`、`key_version=1`、`length(password_ciphertext)=72`；`audit_log` id=4 `enroll/success`、`src_ip=<公司出口IP>`、`detail=id=<已删除设备ID>`（不含密码） |
| 设备侧 heartbeat / sysinfo 真实到达 | 通过 | 等待 40 s 后查询：`heartbeat.last_seen_at=2026-12-23 23:28:37.071848+00`（`beat=t`）、`version_int=1005050`、`conns=0`、`length(sysinfo_json)=270`（含 `cpu`/`hostname`/`id`/`memory`/`os`/`username`/`uuid`/`version=1.5.5`）；enroll→heartbeat 窗口（07:27:00–07:29:30 +08:00）`hhjc-api` 日志 0 条 ERROR/Exception |
| 备份 | 通过 | `hhjc-backup-db.timer` `active`（下次 2026-12-25 03:47 CST）；手工 `systemctl start hhjc-backup-db.service` exit 0，产出 `/var/backups/rustdesk/hhjc-db-20261224-072847.sql.gz`（3,601 字节，`gzip -t` 通过）与同名 `.sha256`（SHA-256 `86aa8faa…8d43a` 两边一致） |

## 已知限制

- **设备侧端点无鉴权**（heartbeat / sysinfo / sysinfo_ver / audit/conn|file|alarm）：按 1.5.5 客户端现状只能靠 `id+uuid` 自报；真实防线是 SEC-17 出口 IP 限源（配置项已留在 `nginx/hhjc-api.conf`，批次 2 启用）；审计限速尚未实现（批次 2 计划）。属残余风险。
- **心跳响应恒为 `{}`**：`strategy` 下发、`disconnect` 断连指令、`/api/switch-grant` 均在批次 2。
- **`reset-password` 不吊销已发 access token**（上限 12 小时）；需要立即失效时重启服务并换 `HHJC_JWT_SECRET`，或等 token 自然过期。
- **无 refresh token**（1.5.5 客户端没有续期流程）；到期后员工需重新登录。
- **无管理界面**：员工、授权、令牌都走 `admin` CLI。
- 验收过程中以错误 HTTP 方法探测（`GET /api/currentUser`、`POST /api/audit/conn/active`）返回 500 并在 `hhjc-api` 日志留下 `HttpRequestMethodNotSupportedException`（405/415 未映射，属 `ApiErrorHandler` 既有小问题，已在后续提交 `09c9370b5` 修复）；正常方法下的鉴权语义不受影响。

## 清理

- 已卸载 HHJCDesk MSI（ProductCode `{8054ABF2-8F5C-4B65-8356-006D1DB6874B}`，DisplayName `HHJCDesk 1.5.5.29966111`，exit 0）；`C:\Program Files\HHJCDesk\` 已不存在；`HHJCDesk` 服务与卸载注册表项均已不存在；官方 `RustDesk` 服务恢复 `Running`，`--get-id` 与卸载前一致（原值略）。
- 生产库验收设备已删除（`rustdesk_id` = `<已删除设备ID>`，`device` 删 1 行、`employee_device` 删 1 行，级联清掉 `device_credential`/`heartbeat`/`address_book_peer`，`device` 现为 0 行），`audit_log` 保留 7 行（`enroll` 2、`login` 3、`password_issued` 1、`ab_peers` 1）。员工 `alice` 与 enroll 令牌未改动。
- 遗留：`C:\ProgramData\HHJC\enroll-result.json`（仅含设备 id、主机名、enroll 时间，无密码）未随卸载删除，已在后续提交中清理（移入回收站）。

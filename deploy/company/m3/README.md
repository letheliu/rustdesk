# M3 API 服务（批次 1 + 批次 2）

公司自建的 RustDesk Pro 替代后端：员工账号登录、只读共享地址簿（每台设备独立密码）、装机 enroll 真实入库、设备侧心跳/sysinfo 与审计；批次 2 增加心跳策略下发/断连指令、SEC-16 Webhook 告警、设备审计端点限速与 180 天留存、地址簿读取审计。
上游源码零改动；服务只监听 `127.0.0.1:${HHJC_PORT}`，由宝塔 Nginx 的 `desk.zoomer.top` vhost 反代 `https://desk.zoomer.top/api/`。

## 目录

| 文件 | 作用 |
|---|---|
| `api/` | Spring Boot 3.5 + Java 17 + Flyway + PostgreSQL（Maven 项目） |
| `init-env.sh` | 生成 `./.env` 与 `/etc/hhjc/api-master.key`（两者都不入库） |
| `install-api.sh` | 装 JRE、建 `hhjc` 用户、起 `pg-hhjc` 容器、装 systemd、等 `/api/ping` |
| `backup-db.sh` | `pg_dump` 到 `/var/backups/rustdesk/hhjc-db-*.sql.gz`（保留 14 天） |
| `systemd/` | `hhjc-api.service`、`hhjc-backup-db.{service,timer}`（每日 03:47，避开 M1 的 03:17） |
| `nginx/hhjc-api.conf` | 设备侧 location 片段 + 注释掉的 SEC-17 `allow/deny` |
| `acceptance-report.md` | M3 批次 1 验收记录 |
| `acceptance-report-batch2.md` | M3 批次 2 验收记录 |

## 首次部署（在 gen 上）

```bash
cd /opt/rustdesk/deploy/company/m3
sudo bash ./install-api.sh
```

脚本会做：装 `openjdk-17-jre-headless` → 建 `hhjc` 系统用户 → 没有 `.env` 就调 `init-env.sh` → 起 `pg-hhjc`
（`postgres:16.3`，`127.0.0.1:5433:5432`，卷 `pg-hhjc-data`）→ 装 systemd 单元并启动 → 轮询 `http://127.0.0.1:8080/api/ping`。
Flyway 在建表时自动跑 `api/src/main/resources/db/migration/V1__init.sql`。

Nginx 片段（一次性）：

```bash
sudo install -m 644 nginx/hhjc-api.conf \
  /www/server/panel/vhost/nginx/extension/desk.zoomerai.cloud/hhjc-api.conf
sudo /www/server/nginx/sbin/nginx -t -c /www/server/nginx/conf/nginx.conf
sudo /www/server/nginx/sbin/nginx -s reload -c /www/server/nginx/conf/nginx.conf
```

## 环境变量（`./.env`，0600 root）

| 变量 | 说明 |
|---|---|
| `HHJC_PORT` | API 监听端口（127.0.0.1），取自 M1 `API_PORT`，默认 8080 |
| `HHJC_DB_URL` / `HHJC_DB_USER` / `HHJC_DB_PASSWORD` | PostgreSQL 连接（`127.0.0.1:5433/hhjc`） |
| `HHJC_JWT_SECRET` | HS256 签名密钥（≥32 字节，`openssl rand -base64 48`） |
| `HHJC_MASTER_KEY_FILE` | 设备密码主密钥文件（`/etc/hhjc/api-master.key`，0600 `hhjc:hhjc`，base64 32 字节） |
| `HHJC_ALERT_WEBHOOK` | 复用 M1 的 `ALERT_WEBHOOK`；非空时启用 SEC-16 告警，为空时不发（启动日志 `alerts disabled`） |
| `HHJC_AUDIT_RETENTION_DAYS` | 可选；`audit_log` 与过期 `revoked_token` 保留天数，默认 180，`0` 表示不清理；`init-env.sh` 新装写入 `180` |
| `HHJC_WORK_HOURS_START` / `HHJC_WORK_HOURS_END` / `HHJC_WORK_TZ` | 可选；工作时间窗口，默认 `08:00` / `20:00` / `Asia/Shanghai`；`start==end` 表示始终非工作时间 |
| `HHJC_AUDIT_RATE_PER_MIN` | 可选；设备审计端点每个客户端 IP 每分钟上限，默认 300，超限返回 429 |

轮换 JWT 密钥会让所有已发 access token 立刻失效（上限 12 小时）；**换主密钥会让所有已入库设备密码无法解密**，必须同时重跑 enroll。
`init-env.sh --force` 会沿用 `.env` 中已有的 `HHJC_DB_PASSWORD`（与主密钥一样不覆盖），只轮换 `HHJC_JWT_SECRET`；若 `.env` 丢失而 `pg-hhjc` 容器仍在，需手动同步密码：`sudo docker exec pg-hhjc psql -U hhjc -d hhjc -c "ALTER USER hhjc PASSWORD '<新密码>'"` 后重启 API。

## 运维 CLI（管理员工、装机令牌、设备授权）

```bash
cd /opt/rustdesk/deploy/company/m3
admin() {
  sudo bash -c 'set -a; . /opt/rustdesk/deploy/company/m3/.env; set +a; exec java -jar /opt/rustdesk/deploy/company/m3/hhjc-api.jar admin "$@"' bash "$@"
}

# 建员工（不带 --password 时从 stdin 读一行，避免密码进 argv/进程列表）
printf '%s\n' '<强密码>' | admin create-employee alice --display-name Alice
printf '%s\n' '<新强密码>' | admin reset-password alice
admin create-enroll-token --label batch-1
admin revoke-enroll-tokens
admin grant alice <rustdesk-id>
admin list-devices alice
admin set-strategy <rustdesk-id> enable-audio=N [<key=value> ...]
admin clear-strategy <rustdesk-id>
admin disconnect <rustdesk-id> [conn-id ...]
admin prune-audit [--days 180]
```

- 密码规则：≥12 位且大小写字母+数字+符号四类齐全。
- `create-enroll-token` 输出 `token=<明文>`，**只打印这一次**（库里只有 sha256）；写进本次装机任务的密码管理器。
- 装机令牌按批次轮换：同一令牌可反复用于多台机器（`POST /api/enroll` 幂等），换批次时 `revoke-enroll-tokens` 再发新的。
- `set-strategy` **整体替换**该设备策略；客户端屏蔽的选项（服务器/Key/2FA/预设元数据等）会被拒绝；`modified_at` 自动递增，设备下次心跳下发。审计写 `action=strategy, result=success, detail=set keys=<按 key 排序>`（只记键）。
- `clear-strategy` 只删除服务端策略、不写回设备；设备已应用的选项不会自动恢复——要回退某项，请 `admin set-strategy <rustdesk-id> <key>=`（空值）。审计写 `action=strategy, result=cleared`。
- `disconnect` 不带 conn-id 时使用该设备最近一次心跳上报的 `conns`；设备下次心跳收到 `disconnect` 后断开，API 写 `audit_log`（`action=disconnect, result=success, detail=conn_ids=...`）。
- `prune-audit` 删除早于 N 天的 `audit_log` 与已过期 `revoked_token`；`backup-db.sh` 在备份成功后自动调用（默认 180 天）。

## 冒烟（本机或任意机器）

```bash
curl -sS https://desk.zoomer.top/api/ping                        # {"ok":true}
curl -sS -o /dev/null -w '%{http_code}\n' -X POST https://desk.zoomer.top/api/currentUser -H 'Content-Type: application/json' -d '{}'   # 401
curl -sS -X POST https://desk.zoomer.top/api/heartbeat -H 'Content-Type: application/json' -d '{"id":"000000000"}'   # {}
curl -sS -X POST https://desk.zoomer.top/api/sysinfo -H 'Content-Type: application/json' -d '{"id":"000000000"}'     # ID_NOT_FOUND
curl -sS -X POST https://desk.zoomer.top/api/sysinfo_ver                             # 1
curl -sS https://desk.zoomer.top/api/enroll -X POST -H 'Content-Type: application/json' -d '{}'   # 403 {"error":"缺少装机令牌"}
```

登录 + 地址簿（把 `<token>` 换成 `/api/login` 返回的 `access_token`）：

```bash
curl -sS https://desk.zoomer.top/api/login -H 'Content-Type: application/json' -d '{"username":"alice","password":"<密码>"}'
curl -sS -X POST 'https://desk.zoomer.top/api/ab/peers?current=1&pageSize=100&ab=shared-development' \
  -H "Authorization: Bearer <token>"
```

## 心跳策略与断连

`POST /api/heartbeat` 除更新心跳外，可按设备返回：
- `strategy: {"config_options": {...}}` 与 `modified_at`：仅当设备已配置策略且请求 `modified_at` 与库中值不同时下发（客户端会把 `modified_at` 写回 `strategy_timestamp`）；
- `disconnect: [conn_id...]`：待下发的断连连接 id 列表，投递后标记已发并写审计。

无内容时仍返回 `{}`。心跳请求的 `conns` 同步存入 `heartbeat.conn_ids_json`，供 `admin disconnect` 不带参数时取用。

## 告警（SEC-16）

`HHJC_ALERT_WEBHOOK` 非空时，以下事件异步 POST `{"text":"hhjc-api: ..."}`（与 M1 `monitor.sh` 同格式；按 key 5 分钟内去重、失败只记日志不阻塞请求、文本不含密码/token）：

- 同 IP 登录限流（5 次/分钟）与账号锁定（15 分钟内 10 次失败）；
- 设备 `/api/audit/alarm` 上报（连接失败/白名单/越权等 `typ`）；
- 非工作时间 `/api/audit/conn` 的 `action=new` 连接（默认周一至周五 08:00–20:00 `Asia/Shanghai`，窗口外与周末算非工作时间）；
- API 未处理异常 5xx（只记异常类名）。

## 备份与恢复

```bash
sudo systemctl start hhjc-backup-db.service      # 立即备份一份
ls -l /var/backups/rustdesk/hhjc-db-*.sql.gz
# 恢复（先停服务，恢复后启服务）
sudo systemctl stop hhjc-api
gunzip -c /var/backups/rustdesk/hhjc-db-<ts>.sql.gz | sudo docker exec -i pg-hhjc psql -U hhjc -d hhjc -v ON_ERROR_STOP=1
sudo systemctl start hhjc-api
```

`backup-db.sh` 在备份并写出 `.sha256` 成功后调用 `java -jar ./hhjc-api.jar admin prune-audit --days "$HHJC_AUDIT_RETENTION_DAYS"`（默认 180，`0` 跳过），删除超期 `audit_log` 与过期 `revoked_token`；修改保留天数改 `.env` 后下次备份生效。

## 日志与排障

```bash
sudo journalctl -u hhjc-api -n 100 --no-pager      # 应用日志（不打印密码/token）
sudo docker logs pg-hhjc --tail 50
sudo -n docker exec pg-hhjc psql -U hhjc -d hhjc -c 'SELECT action, result, count(*) FROM audit_log GROUP BY 1,2 ORDER BY 1'
sudo -n docker exec pg-hhjc psql -U hhjc -d hhjc -c 'SELECT rustdesk_id, hostname, last_seen_at FROM device ORDER BY id'
```

## Known limits（批次 1/2 有意保留）

- **设备侧端点无鉴权**（heartbeat / sysinfo / sysinfo_ver / audit/conn|file|alarm）：按 1.5.5 客户端现状只能靠 `id+uuid` 自报；真实防线是 SEC-17 出口 IP 限源（配置项已留在 `nginx/hhjc-api.conf`，待出口 IP 段清单到位后启用）与审计端点限速（已实现：按客户端 IP 300 次/分钟，超限 429；心跳/sysinfo 仍无应用层限速）。属残余风险。
- 心跳策略下发依赖设备下次心跳（空闲最长 300s，默认 15s；有连接时 3s）；`clear-strategy` 不回滚客户端已应用选项；需空值回退或重新设置。
- 审计限速为单机内存计数、重启清零；客户端对 429 会重试 2 次后丢弃该条审计。
- 告警按 key 5 分钟限频；`HHJC_ALERT_WEBHOOK` 为空时静默不发（启动日志会标注）。
- `reset-password` 不吊销已发 access token（上限 12 小时）；需要立即失效时重启服务并换 `HHJC_JWT_SECRET`，或等 token 自然过期。
- 无管理界面：员工、授权、令牌、策略、断连都走 `admin` CLI。
- 无 refresh token（1.5.5 客户端没有续期流程）；到期后员工需重新登录。
- M1 的 `docker-compose.yml` / `nginx/rd-api.conf.template` 在 gen 上未启用（实际由宝塔 vhost + 手工 Docker 容器承载），属已知遗留，本批次不动。

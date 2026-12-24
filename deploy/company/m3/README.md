# M3 API 服务（批次 1）

公司自建的 RustDesk Pro 替代后端：员工账号登录、只读共享地址簿（每台设备独立密码）、装机 enroll 真实入库、设备侧心跳/sysinfo 与基础审计。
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
| `HHJC_ALERT_WEBHOOK` | 复用 M1 的 `ALERT_WEBHOOK`（批次 2 才真正发告警） |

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
```

- 密码规则：≥12 位且大小写字母+数字+符号四类齐全。
- `create-enroll-token` 输出 `token=<明文>`，**只打印这一次**（库里只有 sha256）；写进本次装机任务的密码管理器。
- 装机令牌按批次轮换：同一令牌可反复用于多台机器（`POST /api/enroll` 幂等），换批次时 `revoke-enroll-tokens` 再发新的。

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

## 备份与恢复

```bash
sudo systemctl start hhjc-backup-db.service      # 立即备份一份
ls -l /var/backups/rustdesk/hhjc-db-*.sql.gz
# 恢复（先停服务，恢复后启服务）
sudo systemctl stop hhjc-api
gunzip -c /var/backups/rustdesk/hhjc-db-<ts>.sql.gz | sudo docker exec -i pg-hhjc psql -U hhjc -d hhjc -v ON_ERROR_STOP=1
sudo systemctl start hhjc-api
```

## 日志与排障

```bash
sudo journalctl -u hhjc-api -n 100 --no-pager      # 应用日志（不打印密码/token）
sudo docker logs pg-hhjc --tail 50
sudo -n docker exec pg-hhjc psql -U hhjc -d hhjc -c 'SELECT action, result, count(*) FROM audit_log GROUP BY 1,2 ORDER BY 1'
sudo -n docker exec pg-hhjc psql -U hhjc -d hhjc -c 'SELECT rustdesk_id, hostname, last_seen_at FROM device ORDER BY id'
```

## Known limits（批次 1 有意保留）

- **设备侧端点无鉴权**（heartbeat / sysinfo / sysinfo_ver / audit/conn|file|alarm）：按 1.5.5 客户端现状只能靠 `id+uuid` 自报；真实防线是 SEC-17 出口 IP 限源（配置项已留在 `nginx/hhjc-api.conf`，批次 2 启用）；审计限速尚未实现（批次 2 计划）。属残余风险。
- 心跳响应恒为 `{}`：`strategy` 下发、`disconnect` 断连指令、`/api/switch-grant` 均在批次 2。
- `reset-password` 不吊销已发 access token（上限 12 小时）；需要立即失效时重启服务并换 `HHJC_JWT_SECRET`，或等 token 自然过期。
- 无管理界面：员工、授权、令牌都走 `admin` CLI。
- 无 refresh token（1.5.5 客户端没有续期流程）；到期后员工需重新登录。
- M1 的 `docker-compose.yml` / `nginx/rd-api.conf.template` 在 gen 上未启用（实际由宝塔 vhost + 手工 Docker 容器承载），属已知遗留，本批次不动。

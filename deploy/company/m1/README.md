# M1 接入层部署手册（hbbs / hbbr / Nginx TLS / 备份 / 监控）

本目录脚本在 Ubuntu 22.04 / 24.04 上以 root 执行，幂等（重复执行不报错、不破坏现状），失败时非零退出。

## 前提

- 仓库克隆到 `/opt/rustdesk`：`systemd/*.service` 的 `ExecStart` 写死了该路径，克隆到别处定时器会以 `status=203/EXEC` 失败。
- 数据目录默认 `/var/lib/rustdesk/data`，在克隆目录之外：`git add -A` 不会把服务器私钥 `id_ed25519` 加进暂存区，`git clean -fdx` 也不会删掉它。
- 机密不入库：`.env`（0600，由 `init-env.sh` 生成）存域名、邮箱、路径与 Webhook，数据目录存服务器私钥 `id_ed25519`，证书在 `/etc/letsencrypt`。脚本用 `set -a; . ./.env; set +a` 读 `.env`（`pin-image.sh` 例外：它直接用 grep/sed 编辑 `.env` 写入镜像 digest）。
- 第 2 节之后的命令都在 `/opt/rustdesk/deploy/company/m1` 目录下执行，交互 shell 里加载 `.env` 也在该目录里做。

## 1. 安装依赖

```bash
apt-get update
apt-get install -y docker.io docker-compose-v2 ufw nginx certbot gettext-base iproute2 curl
systemctl stop nginx
```

Ubuntu 的 nginx 包装完即自启默认站点并占住 80/tcp，所以装完先 `systemctl stop nginx`；80/443 之后由 `certbot.sh` 与 `render-nginx.sh` 接管。

## 2. 初始化配置与自检

```bash
cd /opt/rustdesk/deploy/company/m1
bash init-env.sh --domain rd.example.com --email ops@example.com   # 换成公司真实域名与证书邮箱
bash check-prereqs.sh      # 末行应为 ALL PASS
```

`check-prereqs.sh` 只预检 hbbs/hbbr 的端口（21115/tcp、21116/tcp、21116/udp、21117/tcp）；80/443 由 nginx 持有，不在预检范围。端口被占用时会把占用进程一并打印（`ss -ltnp`）；域名未解析到本机公网 IP 也会 FAIL。重复执行 `init-env.sh` 不会覆盖已有 `.env`，要覆盖加 `--force`（保留已固定的 `RUSTDESK_SERVER_IMAGE`）。

## 3. 固定镜像并启动容器

```bash
bash pin-image.sh          # 把 rustdesk/rustdesk-server 的 digest 写进 .env
bash firewall.sh           # 先收紧入站，再启动容器
bash up.sh
sleep 5
bash verify-m1.sh          # 末行输出 KEY=…，记进运维手册，不入库
```

`firewall.sh` 必须在 `up.sh` 之前：hbbs/hbbr 用 `network_mode: host`，Docker 不加任何 iptables 过滤，容器一起来 21118/21119 就直接对公网监听。`firewall.sh` 幂等，之后按第 4 节再跑一次也无害。

## 4. 防火墙、证书与反代

```bash
ufw status numbered | grep -E '21118|21119' ; echo "grep exit=$?"   # 期望 grep exit=1（无 21118/21119 规则）
bash firewall.sh
bash certbot.sh            # 申请证书并做一次续期演练（--standalone 会短暂停 nginx 让出 80）
bash render-nginx.sh       # 渲染 /etc/nginx/sites-enabled/rd-api.conf 并重载
set -a; . ./.env; set +a
curl -sS -o /dev/null -w '%{http_code}\n' "https://${RD_DOMAIN}/api/ping"   # 期望 502（M3 的 API 尚未部署）
```

`ufw status numbered` 应只含 7 个端口的允许规则：22/tcp、80/tcp、443/tcp、21115/tcp、21116/tcp、21116/udp、21117/tcp（Ubuntu 默认 `IPV6=yes`，每条规则会同时列出 v4 与 v6 两行，共 14 行）。**21118 与 21119 必须关闭**：在服务器上 `curl -fsS https://api.ipify.org` 取公网 IP 记为 `SERVER_IP`，再从另一台公网机器 `nc -zv -w 3 "$SERVER_IP" 21118` 与 `nc -zv -w 3 "$SERVER_IP" 21119`，两次都应连接失败。

## 5. 备份、演练与定时器

```bash
bash backup.sh
bash restore-drill.sh      # 期望 PASS: 恢复演练通过
cp systemd/rustdesk-backup.* systemd/rustdesk-monitor.* /etc/systemd/system/
systemctl daemon-reload
systemctl start rustdesk-backup.service
systemctl show -p ExecMainStatus rustdesk-backup.service     # 期望 ExecMainStatus=0
systemctl start rustdesk-monitor.service
systemctl show -p ExecMainStatus rustdesk-monitor.service    # 期望 ExecMainStatus=0
systemctl enable --now rustdesk-backup.timer rustdesk-monitor.timer
systemctl list-timers rustdesk-backup.timer rustdesk-monitor.timer
journalctl -t rustdesk-monitor -n 5 --no-pager | grep 'metrics iface=' | tail -1
```

## 注意事项

- 备份保留 14 天（`backup.sh` 里 `-mtime +14`），归档权限 0600（`umask 077`）；`restore-drill.sh` 校验最新归档里私钥 `id_ed25519` 存在且非空、`id_ed25519.pub` 与现网一致。
- `monitor.sh` 每 5 分钟跑一次，每次向 syslog 写一行 `metrics iface=… rx_kBps=… tx_kBps=… relay_conns=… hbbs_log_errors=… disk_use_pct=…`，异常时多写一行告警，并在 `ALERT_WEBHOOK` 非空时 POST `{"text":"…"}`。公网 hbbs 会持续收到扫描噪声，确认这些日志与注册/打洞无关后，在 `.env` 追加 `HBBS_LOG_ERROR_MAX`，值取实测的噪声行数（`init-env.sh --force` 会按固定 7 个键重写 `.env`，追加的键需要重新写回）。
- 没有告警去重：故障期间每次运行（5 分钟）都会 POST 一次，接收端需自行聚合。
- `connectivity-report.md` 必须在真实主机上按计划 Task 7 实测后填写，不得留空或写待补。

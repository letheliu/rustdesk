#!/usr/bin/env bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"

force=0
while [[ $# -gt 0 ]]; do
  case "$1" in
    --force) force=1; shift ;;
    *) echo "未知参数: $1" >&2; exit 2 ;;
  esac
done

if [[ -f ./.env && ${force} -eq 0 ]]; then
  echo ".env 已存在，保持不变（如需覆盖加 --force）"
  exit 0
fi

prev_db_password=""
if [[ -f ./.env ]]; then
  prev_db_password=$(grep -m1 '^HHJC_DB_PASSWORD=' ./.env | cut -d= -f2- | sed 's/^"//; s/"$//' || true)
fi

m1_env="../m1/.env"
if [[ ! -f "${m1_env}" ]]; then
  echo "找不到 ${m1_env}；请先完成 M1 部署" >&2
  exit 1
fi
api_port=$(grep -m1 '^API_PORT=' "${m1_env}" | cut -d= -f2- | sed "s/^'//; s/'\$//; s/\\\\//g" || true)
webhook=$(grep -m1 '^ALERT_WEBHOOK=' "${m1_env}" | cut -d= -f2- | sed "s/^'//; s/'\$//; s/\\\\//g" || true)
api_port=${api_port:-8080}

master_key_file=/etc/hhjc/api-master.key
if id -u hhjc >/dev/null 2>&1; then
  sudo -n install -d -m 700 -o hhjc -g hhjc /etc/hhjc
else
  sudo -n install -d -m 700 /etc/hhjc
fi
if [[ ! -f "${master_key_file}" ]]; then
  openssl rand -base64 32 | tr -d '\n' | sudo -n tee "${master_key_file}" >/dev/null
fi
sudo -n chmod 600 "${master_key_file}"
if id -u hhjc >/dev/null 2>&1; then
  sudo -n chown hhjc:hhjc "${master_key_file}"
fi

db_password=${prev_db_password:-$(openssl rand -hex 24)}
jwt_secret=$(openssl rand -base64 48 | tr -d '\n')

{
  printf 'HHJC_PORT="%s"\n' "${api_port}"
  printf 'HHJC_DB_URL="jdbc:postgresql://127.0.0.1:5433/hhjc"\n'
  printf 'HHJC_DB_USER="hhjc"\n'
  printf 'HHJC_DB_PASSWORD="%s"\n' "${db_password}"
  printf 'HHJC_JWT_SECRET="%s"\n' "${jwt_secret}"
  printf 'HHJC_MASTER_KEY_FILE="%s"\n' "${master_key_file}"
  printf 'HHJC_ALERT_WEBHOOK="%s"\n' "${webhook}"
  printf 'HHJC_AUDIT_RETENTION_DAYS="180"\n'
} > ./.env
chmod 600 ./.env
if [[ -n "${prev_db_password}" ]]; then
  echo "已生成 ./.env（沿用已有 HHJC_DB_PASSWORD；JWT secret 为新随机值；主密钥在 ${master_key_file}）"
else
  echo "已生成 ./.env（DB 密码与 JWT secret 为新随机值；主密钥在 ${master_key_file}）"
fi

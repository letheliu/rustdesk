#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

domain=""; email=""; data_dir="/opt/rustdesk/data"; backup_dir="/var/backups/rustdesk"
api_port="8080"; webhook=""; force=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --domain)     domain="$2"; shift 2 ;;
    --email)      email="$2"; shift 2 ;;
    --data-dir)   data_dir="$2"; shift 2 ;;
    --backup-dir) backup_dir="$2"; shift 2 ;;
    --api-port)   api_port="$2"; shift 2 ;;
    --webhook)    webhook="$2"; shift 2 ;;
    --force)      force=1; shift ;;
    *) echo "未知参数: $1" >&2; exit 2 ;;
  esac
done

[[ -n "${domain}" && -n "${email}" ]] || {
  echo "用法: $0 --domain <域名> --email <证书邮箱> [--data-dir <目录>] [--backup-dir <目录>] [--api-port <端口>] [--webhook <url>] [--force]" >&2
  exit 2
}

if [[ -f ./.env && ${force} -eq 0 ]]; then
  echo ".env 已存在；如需覆盖请加 --force" >&2
  exit 1
fi

mkdir -p "${data_dir}" "${backup_dir}"
chmod 700 "${data_dir}" "${backup_dir}"

cat > ./.env <<EOF
RD_DOMAIN=${domain}
CERTBOT_EMAIL=${email}
DATA_DIR=${data_dir}
BACKUP_DIR=${backup_dir}
API_PORT=${api_port}
ALERT_WEBHOOK=${webhook}
RUSTDESK_SERVER_IMAGE=
EOF
chmod 600 ./.env
echo "已生成 ./.env（镜像 digest 由 pin-image.sh 补齐）"

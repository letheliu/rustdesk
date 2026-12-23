#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

domain=""; email=""; data_dir="/var/lib/rustdesk/data"; backup_dir="/var/backups/rustdesk"
api_port="8080"; webhook=""; force=0

while [[ $# -gt 0 ]]; do
  case "$1" in
    --force) force=1; shift; continue ;;
    --domain|--email|--data-dir|--backup-dir|--api-port|--webhook) ;;
    *) echo "未知参数: $1" >&2; exit 2 ;;
  esac
  [[ $# -ge 2 ]] || { echo "缺少参数值: $1" >&2; exit 2; }
  case "$1" in
    --domain)     domain="$2" ;;
    --email)      email="$2" ;;
    --data-dir)   data_dir="$2" ;;
    --backup-dir) backup_dir="$2" ;;
    --api-port)   api_port="$2" ;;
    --webhook)    webhook="$2" ;;
  esac
  shift 2
done

[[ -n "${domain}" && -n "${email}" ]] || {
  echo "用法: $0 --domain <域名> --email <证书邮箱> [--data-dir <目录>] [--backup-dir <目录>] [--api-port <端口>] [--webhook <url>] [--force]" >&2
  exit 2
}
[[ "${api_port}" =~ ^[0-9]+$ ]] || { echo "--api-port 必须为数字" >&2; exit 2; }

if [[ -f ./.env && ${force} -eq 0 ]]; then
  echo ".env 已存在，保持不变（如需覆盖加 --force）"
  exit 0
fi

prev_image=""
if [[ -f ./.env ]]; then
  prev_image=$(grep -m1 '^RUSTDESK_SERVER_IMAGE=' ./.env | cut -d= -f2- | sed "s/^'//; s/'\$//" || true)
fi

mkdir -p "${data_dir}" "${backup_dir}"
chmod 700 "${data_dir}" "${backup_dir}"

{
  printf 'RD_DOMAIN=%q\n' "${domain}"
  printf 'CERTBOT_EMAIL=%q\n' "${email}"
  printf 'DATA_DIR=%q\n' "${data_dir}"
  printf 'BACKUP_DIR=%q\n' "${backup_dir}"
  printf 'API_PORT=%q\n' "${api_port}"
  printf 'ALERT_WEBHOOK=%q\n' "${webhook}"
  printf 'RUSTDESK_SERVER_IMAGE=%q\n' "${prev_image}"
} > ./.env
chmod 600 ./.env
echo "已生成 ./.env（镜像 digest 由 pin-image.sh 补齐）"

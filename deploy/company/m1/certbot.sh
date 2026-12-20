#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[[ -f ./.env ]] || { echo "缺少 .env，请先运行 ./init-env.sh" >&2; exit 1; }
set -a; . ./.env; set +a
: "${RD_DOMAIN:?RD_DOMAIN 未在 .env 中设置}"
: "${CERTBOT_EMAIL:?CERTBOT_EMAIL 未在 .env 中设置}"

certbot certonly --standalone \
  --pre-hook "systemctl stop nginx" \
  --post-hook "systemctl start nginx" \
  -d "${RD_DOMAIN}" \
  --non-interactive --agree-tos -m "${CERTBOT_EMAIL}" \
  --keep-until-expiring
certbot renew --dry-run

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

certbot certonly --standalone \
  --pre-hook "systemctl stop nginx" \
  --post-hook "systemctl start nginx" \
  -d "${RD_DOMAIN}" \
  --non-interactive --agree-tos -m "${CERTBOT_EMAIL}" \
  --keep-until-expiring
certbot renew --dry-run

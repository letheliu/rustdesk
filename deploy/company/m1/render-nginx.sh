#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

export RD_DOMAIN API_PORT
envsubst '${RD_DOMAIN} ${API_PORT}' < ./nginx/rd-api.conf.template > /etc/nginx/sites-available/rd-api.conf
ln -sfn /etc/nginx/sites-available/rd-api.conf /etc/nginx/sites-enabled/rd-api.conf
nginx -t
systemctl reload nginx
echo "nginx 配置已渲染并重载"

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[[ -f ./.env ]] || { echo "缺少 .env，请先运行 ./init-env.sh" >&2; exit 1; }
set -a; . ./.env; set +a
: "${RD_DOMAIN:?RD_DOMAIN 未在 .env 中设置}"
: "${API_PORT:?API_PORT 未在 .env 中设置}"
command -v envsubst >/dev/null || { echo "缺少 envsubst，请先 apt-get install -y gettext-base" >&2; exit 1; }

export RD_DOMAIN API_PORT
tmp=$(mktemp /etc/nginx/sites-available/rd-api.conf.XXXXXX)
trap 'rm -f "${tmp}"' EXIT
envsubst '${RD_DOMAIN} ${API_PORT}' < ./nginx/rd-api.conf.template > "${tmp}"
chmod 644 "${tmp}"
mv "${tmp}" /etc/nginx/sites-available/rd-api.conf
ln -sfn /etc/nginx/sites-available/rd-api.conf /etc/nginx/sites-enabled/rd-api.conf
rm -f /etc/nginx/sites-enabled/default
if ! nginx -t; then
  rm -f /etc/nginx/sites-enabled/rd-api.conf
  echo "nginx -t 失败，已撤销 rd-api.conf 的启用；常见原因是证书尚未签发（先跑 certbot.sh）" >&2
  exit 1
fi
systemctl reload-or-restart nginx
echo "nginx 配置已渲染并重载"

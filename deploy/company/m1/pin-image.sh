#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

[[ -f ./.env ]] || { echo "缺少 .env，请先运行 ./init-env.sh" >&2; exit 1; }

docker pull rustdesk/rustdesk-server:latest
digest=$(docker image inspect --format '{{index .RepoDigests 0}}' rustdesk/rustdesk-server:latest)
[[ "${digest}" == rustdesk/rustdesk-server@sha256:* ]] || { echo "无法取得镜像 digest" >&2; exit 1; }

tmp=$(mktemp ./.env.XXXXXX)
trap 'rm -f "${tmp}"' EXIT
if grep -q '^RUSTDESK_SERVER_IMAGE=' ./.env; then
  sed "s|^RUSTDESK_SERVER_IMAGE=.*|RUSTDESK_SERVER_IMAGE=${digest}|" ./.env > "${tmp}"
else
  cat ./.env > "${tmp}"
  echo "RUSTDESK_SERVER_IMAGE=${digest}" >> "${tmp}"
fi
mv "${tmp}" ./.env
echo "已固定镜像: ${digest}"

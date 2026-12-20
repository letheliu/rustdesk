#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

docker pull rustdesk/rustdesk-server:latest
digest=$(docker image inspect --format '{{index .RepoDigests 0}}' rustdesk/rustdesk-server:latest)
[[ "${digest}" == rustdesk/rustdesk-server@sha256:* ]] || { echo "无法取得镜像 digest" >&2; exit 1; }

if grep -q '^RUSTDESK_SERVER_IMAGE=' ./.env; then
  sed -i.bak "s|^RUSTDESK_SERVER_IMAGE=.*|RUSTDESK_SERVER_IMAGE=${digest}|" ./.env && rm -f ./.env.bak
else
  echo "RUSTDESK_SERVER_IMAGE=${digest}" >> ./.env
fi
echo "已固定镜像: ${digest}"

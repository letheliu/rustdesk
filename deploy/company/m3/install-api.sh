#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

if [[ ${EUID} -ne 0 ]]; then
  SUDO=(sudo -n)
else
  SUDO=()
fi
run() { "${SUDO[@]}" "$@"; }

if [[ ! -f ./hhjc-api.jar ]]; then
  echo "缺少 hhjc-api.jar，请先上传构建产物到 $(pwd)/hhjc-api.jar" >&2
  exit 1
fi

if ! java -version 2>&1 | grep 'version "17' >/dev/null; then
  echo "安装 openjdk-17-jre-headless ..."
  run apt-get update -qq
  run env DEBIAN_FRONTEND=noninteractive apt-get install -y -qq openjdk-17-jre-headless
fi
java -version 2>&1 | sed -n '1p'

if ! command -v curl >/dev/null 2>&1; then
  run apt-get update -qq
  run env DEBIAN_FRONTEND=noninteractive apt-get install -y -qq curl
fi

if ! id -u hhjc >/dev/null 2>&1; then
  run useradd --system --no-create-home --shell /usr/sbin/nologin hhjc
fi

if [[ ! -f ./.env ]]; then
  bash ./init-env.sh
fi
run chown -R hhjc:hhjc /etc/hhjc
run chmod 700 /etc/hhjc
run chmod 600 /etc/hhjc/api-master.key

set -a; . ./.env; set +a
: "${HHJC_DB_PASSWORD:?HHJC_DB_PASSWORD 为空}"
: "${HHJC_PORT:=8080}"

if ! run docker ps -a --format '{{.Names}}' | grep -x 'pg-hhjc' >/dev/null; then
  run docker volume create pg-hhjc-data >/dev/null
  run docker run -d --name pg-hhjc --restart unless-stopped \
    -p 127.0.0.1:5433:5432 \
    -e POSTGRES_DB=hhjc \
    -e POSTGRES_USER=hhjc \
    -e POSTGRES_PASSWORD="${HHJC_DB_PASSWORD}" \
    -v pg-hhjc-data:/var/lib/postgresql/data \
    postgres:16.3 >/dev/null
fi
for _ in $(seq 1 30); do
  if run docker exec pg-hhjc pg_isready -U hhjc -d hhjc >/dev/null 2>&1; then break; fi
  sleep 1
done
run docker exec pg-hhjc pg_isready -U hhjc -d hhjc >/dev/null

run chown -R root:root "$(pwd)"
run find "$(pwd)" -type f -name '*.sh' -exec chmod 755 {} +
run chown root:hhjc "$(pwd)/hhjc-api.jar"
run chmod 640 "$(pwd)/hhjc-api.jar"
run chmod 600 "$(pwd)/.env"

run install -m 644 systemd/hhjc-api.service /etc/systemd/system/hhjc-api.service
run install -m 644 systemd/hhjc-backup-db.service /etc/systemd/system/hhjc-backup-db.service
run install -m 644 systemd/hhjc-backup-db.timer /etc/systemd/system/hhjc-backup-db.timer
run systemctl daemon-reload
run systemctl enable hhjc-api.service hhjc-backup-db.timer
run systemctl restart hhjc-api.service
run systemctl start hhjc-backup-db.timer

ok=0
for _ in $(seq 1 40); do
  if curl -fsS "http://127.0.0.1:${HHJC_PORT}/api/ping" 2>/dev/null | grep '"ok":true' >/dev/null; then
    ok=1
    break
  fi
  sleep 1
done
if [[ ${ok} -ne 1 ]]; then
  echo "hhjc-api 未就绪，最近日志：" >&2
  run journalctl -u hhjc-api.service -n 60 --no-pager >&2 || true
  exit 1
fi
echo "OK: hhjc-api 就绪（127.0.0.1:${HHJC_PORT}），数据库容器 pg-hhjc（127.0.0.1:5433）"

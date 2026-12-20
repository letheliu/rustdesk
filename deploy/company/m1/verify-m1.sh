#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
[[ -f ./.env ]] || { echo "缺少 .env，请先运行 ./init-env.sh" >&2; exit 1; }
set -a; . ./.env; set +a
: "${DATA_DIR:?DATA_DIR 未在 .env 中设置}"

fail=0
for c in hbbs hbbr; do
  state=$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null || echo "missing")
  if [[ "${state}" == "true" ]]; then
    echo "PASS: 容器 ${c} 运行中"
  else
    echo "FAIL: 容器 ${c} 未运行（${state}）"; fail=1
  fi
done

listen_tcp=$(ss -ltn | awk 'NR>1 {print $4}')
for p in 21115 21116 21117; do
  if grep -qE "[:.]${p}\$" <<<"${listen_tcp}"; then
    echo "PASS: ${p}/tcp 监听中"
  else
    echo "FAIL: ${p}/tcp 未监听"; fail=1
  fi
done

listen_udp=$(ss -lun | awk 'NR>1 {print $4}')
if grep -qE "[:.]21116\$" <<<"${listen_udp}"; then
  echo "PASS: 21116/udp 监听中"
else
  echo "FAIL: 21116/udp 未监听"; fail=1
fi

if [[ -s "${DATA_DIR}/id_ed25519.pub" ]]; then
  echo "PASS: Key 文件存在"
else
  echo "FAIL: ${DATA_DIR}/id_ed25519.pub 不存在"; fail=1
fi

if [[ $fail -eq 0 ]]; then
  echo "PASS"
  echo "KEY=$(cat "${DATA_DIR}/id_ed25519.pub")"
fi
exit $fail

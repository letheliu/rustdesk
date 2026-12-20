#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

fail=0
for c in hbbs hbbr; do
  state=$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null || echo "missing")
  if [[ "${state}" == "true" ]]; then
    echo "PASS: 容器 ${c} 运行中"
  else
    echo "FAIL: 容器 ${c} 未运行（${state}）"; fail=1
  fi
done

for p in 21115 21116 21117; do
  if ss -ltn | awk '{print $4}' | grep -qE "[:.]${p}\$"; then
    echo "PASS: ${p}/tcp 监听中"
  else
    echo "FAIL: ${p}/tcp 未监听"; fail=1
  fi
done

if ss -lun | awk '{print $4}' | grep -qE "[:.]21116\$"; then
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

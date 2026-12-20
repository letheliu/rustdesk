#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

fail=0
check() { # check <描述> <命令...>
  local desc="$1"; shift
  if "$@" >/dev/null 2>&1; then
    echo "PASS: ${desc}"
  else
    echo "FAIL: ${desc}"
    fail=1
  fi
}

[[ "$(uname -s)" == "Linux" ]] || { echo "FAIL: 仅支持 Linux 服务器"; exit 1; }

if [[ ! -f ./.env ]]; then
  echo "FAIL: 缺少 .env，请先运行 ./init-env.sh"
  exit 1
fi
set -a; . ./.env; set +a

# RUSTDESK_SERVER_IMAGE 由 Task 2 的 pin-image.sh 写入，此处不校验
for v in RD_DOMAIN CERTBOT_EMAIL DATA_DIR BACKUP_DIR API_PORT; do
  [[ -n "${!v:-}" ]] || { echo "FAIL: .env 缺少 ${v}"; fail=1; }
done

check "docker 可用" docker version
check "docker compose v2 可用" docker compose version
check "ufw 可用" ufw version
check "nginx 可用" nginx -v
check "certbot 可用" certbot --version
check "ss 可用" ss --version

for p in 21115 21116 21117 443; do
  if ss -ltn | awk '{print $4}' | grep -qE "[:.]${p}\$"; then
    echo "FAIL: 端口 ${p}/tcp 已被占用"; fail=1
  else
    echo "PASS: 端口 ${p}/tcp 空闲"
  fi
done

if ss -lun | awk '{print $4}' | grep -qE "[:.]21116\$"; then
  echo "FAIL: 端口 21116/udp 已被占用"; fail=1
else
  echo "PASS: 端口 21116/udp 空闲"
fi

resolved=$(getent ahostsv4 "${RD_DOMAIN}" | awk '{print $1}' | sort -u)
pub_ip=$(curl -fsS -m 5 https://api.ipify.org 2>/dev/null || curl -fsS -m 5 https://ifconfig.me/ip 2>/dev/null || true)
if [[ -n "${pub_ip}" ]] && grep -qx "${pub_ip}" <<<"${resolved}"; then
  echo "PASS: 域名 ${RD_DOMAIN} 解析到本机公网 IP ${pub_ip}"
else
  echo "FAIL: 域名 ${RD_DOMAIN} 未解析到本机公网 IP（解析结果: ${resolved:-无}，本机公网 IP: ${pub_ip:-未知}）"
  fail=1
fi

avail_kb=$(df -Pk "$(dirname "${DATA_DIR}")" | awk 'NR==2 {print $4}')
if [[ "${avail_kb}" -lt 1048576 ]]; then
  echo "FAIL: 数据目录所在分区可用空间不足 1 GiB"; fail=1
else
  echo "PASS: 磁盘可用空间 ${avail_kb} KiB"
fi

[[ $fail -eq 0 ]] && echo "ALL PASS"
exit $fail

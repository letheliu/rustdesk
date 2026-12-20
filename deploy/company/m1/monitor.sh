#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

# 近 10 分钟内「注册失败 / 打洞异常」日志行数的告警阈值；可在 .env 追加同名键覆盖
HBBS_LOG_ERROR_MAX="${HBBS_LOG_ERROR_MAX:-0}"

problems=()
for c in hbbs hbbr; do
  state=$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null || echo "missing")
  [[ "${state}" == "true" ]] || problems+=("容器 ${c} 未运行(${state})")
done

for p in 21116 21117; do
  ss -ltn | awk '{print $4}' | grep -qE "[:.]${p}\$" || problems+=("${p}/tcp 未监听")
done

use_pct=$(df -P "${DATA_DIR}" | awk 'NR==2 {gsub(/%/,"",$5); print $5}')
[[ "${use_pct}" -lt 80 ]] || problems+=("数据分区使用率 ${use_pct}% ≥ 80%")

hbbs_err=$(docker logs --since 10m hbbs 2>&1 \
  | grep -ciE 'register.*(fail|error)|(fail|error).*register|punch.*(fail|error)|(fail|error).*punch' || true)
[[ "${hbbs_err}" -le "${HBBS_LOG_ERROR_MAX}" ]] || problems+=("hbbs 近 10 分钟注册失败/打洞异常日志 ${hbbs_err} 行 > ${HBBS_LOG_ERROR_MAX}")

iface=$(ip route show default | awk '{print $5; exit}')
rx1=$(awk -v i="${iface}:" '$1==i {print $2}' /proc/net/dev)
tx1=$(awk -v i="${iface}:" '$1==i {print $10}' /proc/net/dev)
sleep 5
rx2=$(awk -v i="${iface}:" '$1==i {print $2}' /proc/net/dev)
tx2=$(awk -v i="${iface}:" '$1==i {print $10}' /proc/net/dev)
if [[ -z "${rx1}" || -z "${rx2}" ]]; then
  rx_kbps=-1; tx_kbps=-1
  problems+=("无法读取网卡 ${iface:-未知} 的流量计数")
else
  rx_kbps=$(( (rx2 - rx1) / 5 / 1024 ))
  tx_kbps=$(( (tx2 - tx1) / 5 / 1024 ))
fi

relay_conns=$(ss -tn state established '( sport = :21117 )' | tail -n +2 | wc -l | tr -d ' ')
logger -t rustdesk-monitor "metrics iface=${iface:-unknown} rx_kBps=${rx_kbps} tx_kBps=${tx_kbps} relay_conns=${relay_conns} hbbs_log_errors=${hbbs_err} disk_use_pct=${use_pct}"

if [[ ${#problems[@]} -eq 0 ]]; then
  echo "OK"
  exit 0
fi

msg="rustdesk-monitor: $(IFS='; '; echo "${problems[*]}")"
echo "${msg}" >&2
logger -t rustdesk-monitor "${msg}"
if [[ -n "${ALERT_WEBHOOK:-}" ]]; then
  curl -fsS -m 10 -H 'Content-Type: application/json' \
    -d "{\"text\":\"${msg}\"}" "${ALERT_WEBHOOK}" || true
fi
exit 1

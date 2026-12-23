#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

problems=()

if [[ ! -f ./.env ]]; then
  logger -t rustdesk-monitor "metrics iface=unknown rx_kBps=0 tx_kBps=0 relay_conns=0 hbbs_log_errors=0 disk_use_pct=unknown"
  msg="rustdesk-monitor: 缺少 .env，请先运行 ./init-env.sh"
  echo "${msg}" >&2
  logger -t rustdesk-monitor "${msg}"
  exit 1
fi

set -a; . ./.env; set +a

# 近 10 分钟内「注册失败 / 打洞异常」日志行数的告警阈值；可在 .env 追加同名键覆盖
HBBS_LOG_ERROR_MAX="${HBBS_LOG_ERROR_MAX:-0}"
if [[ ! "${HBBS_LOG_ERROR_MAX}" =~ ^[0-9]+$ ]]; then
  problems+=("HBBS_LOG_ERROR_MAX 非数字: ${HBBS_LOG_ERROR_MAX}")
  HBBS_LOG_ERROR_MAX=0
fi

for c in hbbs hbbr; do
  state=$(docker inspect -f '{{.State.Running}}' "$c" 2>/dev/null || echo "missing")
  [[ "${state}" == "true" ]] || problems+=("容器 ${c} 未运行(${state})")
done

listen_tcp=$(ss -ltn 2>/dev/null | awk 'NR>1 {print $4}' || true)
for p in 21116 21117; do
  grep -qE "[:.]${p}\$" <<<"${listen_tcp}" || problems+=("${p}/tcp 未监听")
done

use_pct="unknown"
if [[ -n "${DATA_DIR:-}" ]]; then
  raw_pct=$(df -P "${DATA_DIR}" 2>/dev/null | awk 'NR==2 {gsub(/%/,"",$5); print $5}' || true)
  if [[ "${raw_pct}" =~ ^[0-9]+$ ]]; then
    use_pct="${raw_pct}"
    [[ "${use_pct}" -lt 80 ]] || problems+=("数据分区使用率 ${use_pct}% ≥ 80%")
  else
    problems+=("无法读取 ${DATA_DIR} 的磁盘使用率")
  fi
else
  problems+=("DATA_DIR 未在 .env 中设置")
fi

hbbs_err=0
raw_err=$(docker logs --since 10m hbbs 2>&1 \
  | grep -ciE 'register.*(fail|error)|(fail|error).*register|punch.*(fail|error)|(fail|error).*punch' || true)
if [[ "${raw_err}" =~ ^[0-9]+$ ]]; then
  hbbs_err="${raw_err}"
fi
[[ "${hbbs_err}" -le "${HBBS_LOG_ERROR_MAX}" ]] || problems+=("hbbs 近 10 分钟注册失败/打洞异常日志 ${hbbs_err} 行 > ${HBBS_LOG_ERROR_MAX}")

iface=$(ip route show default 2>/dev/null | awk '{for(i=1;i<=NF;i++) if($i=="dev"){print $(i+1); exit}}' || true)
rx_kbps=-1; tx_kbps=-1
rx1=$(awk -v i="${iface}:" '$1==i {print $2}' /proc/net/dev 2>/dev/null || true)
tx1=$(awk -v i="${iface}:" '$1==i {print $10}' /proc/net/dev 2>/dev/null || true)
sleep 5
rx2=$(awk -v i="${iface}:" '$1==i {print $2}' /proc/net/dev 2>/dev/null || true)
tx2=$(awk -v i="${iface}:" '$1==i {print $10}' /proc/net/dev 2>/dev/null || true)
if [[ -z "${rx1}" || -z "${rx2}" || -z "${tx1}" || -z "${tx2}" ]]; then
  problems+=("无法读取网卡 ${iface:-未知} 的流量计数")
else
  drx=$(( rx2 - rx1 )); dtx=$(( tx2 - tx1 ))
  if (( drx < 0 )); then drx=0; fi
  if (( dtx < 0 )); then dtx=0; fi
  rx_kbps=$(( drx / 5 / 1024 ))
  tx_kbps=$(( dtx / 5 / 1024 ))
fi

relay_conns=$(ss -tn state established '( sport = :21117 )' 2>/dev/null | tail -n +2 | wc -l | tr -d ' ' || true)
if [[ ! "${relay_conns}" =~ ^[0-9]+$ ]]; then relay_conns=0; fi
logger -t rustdesk-monitor "metrics iface=${iface:-unknown} rx_kBps=${rx_kbps} tx_kBps=${tx_kbps} relay_conns=${relay_conns} hbbs_log_errors=${hbbs_err} disk_use_pct=${use_pct}"

if [[ ${#problems[@]} -eq 0 ]]; then
  echo "OK"
  exit 0
fi

msg="rustdesk-monitor: $(printf '%s; ' "${problems[@]}" | sed 's/; $//')"
echo "${msg}" >&2
logger -t rustdesk-monitor "${msg}"
if [[ -n "${ALERT_WEBHOOK:-}" ]]; then
  payload=${msg//\\/\\\\}
  payload=${payload//\"/\\\"}
  curl -fsS -m 10 -H 'Content-Type: application/json' \
    -d "{\"text\":\"${payload}\"}" "${ALERT_WEBHOOK}" \
    || logger -t rustdesk-monitor "webhook 发送失败"
fi
exit 1

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

latest=$(ls -1t "${BACKUP_DIR}"/data-*.tar.gz 2>/dev/null | head -1 || true)
[[ -n "${latest}" ]] || { echo "FAIL: ${BACKUP_DIR} 下没有备份" >&2; exit 1; }

tmp=$(mktemp -d)
trap 'rm -rf "${tmp}"' EXIT
tar -xzf "${latest}" -C "${tmp}"
[[ -s "${tmp}/id_ed25519" ]] || { echo "FAIL: 备份缺少私钥 id_ed25519" >&2; exit 1; }
diff -u "${tmp}/id_ed25519.pub" "${DATA_DIR}/id_ed25519.pub"
echo "PASS: 恢复演练通过（${latest}）"

#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a
umask 077

mkdir -p "${BACKUP_DIR}"
ts=$(date +%Y%m%d-%H%M%S)
out="${BACKUP_DIR}/data-${ts}.tar.gz"

tar -czf "${out}" -C "${DATA_DIR}" .
sha256sum "${out}" > "${out}.sha256"
find "${BACKUP_DIR}" -name 'data-*.tar.gz*' -mtime +14 -delete
echo "备份完成: ${out}"

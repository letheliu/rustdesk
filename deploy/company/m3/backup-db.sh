#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"
set -a; . ./.env; set +a

backup_dir=""
if [[ -f ../m1/.env ]]; then
  backup_dir=$(grep -m1 '^BACKUP_DIR=' ../m1/.env | cut -d= -f2- | sed "s/^'//; s/'\$//; s/\\\\//g" || true)
fi
backup_dir=${backup_dir:-/var/backups/rustdesk}
db_name=${HHJC_DB_NAME:-hhjc}
: "${HHJC_DB_PASSWORD:?HHJC_DB_PASSWORD 为空}"

umask 077
mkdir -p "${backup_dir}"
ts=$(date +%Y%m%d-%H%M%S)
out="${backup_dir}/hhjc-db-${ts}.sql.gz"

docker exec -e PGPASSWORD="${HHJC_DB_PASSWORD}" pg-hhjc \
  pg_dump -U "${HHJC_DB_USER:-hhjc}" -d "${db_name}" --no-owner --clean --if-exists | gzip -9 > "${out}"
sha256sum "${out}" > "${out}.sha256"
retention_days=${HHJC_AUDIT_RETENTION_DAYS:-180}
if [[ ! "${retention_days}" =~ ^[0-9]+$ ]]; then
  echo "HHJC_AUDIT_RETENTION_DAYS 非数字: ${retention_days}" >&2
  exit 1
fi
if [[ "${retention_days}" -gt 0 ]]; then
  java -jar ./hhjc-api.jar admin prune-audit --days "${retention_days}"
fi
find "${backup_dir}" -name 'hhjc-db-*.sql.gz*' -mtime +14 -delete
echo "备份完成: ${out}"

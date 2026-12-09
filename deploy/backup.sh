#!/bin/sh
# Dumps the database of the running compose stack to a dated, compressed file.
#   ./deploy/backup.sh [directory]        (default: ./backups)
# Restoring (stop the API, recreate the database, load the dump, change the sync epoch so
# phones re-upload what only they have) is described in README.md, "Backups".
set -eu
cd "$(dirname "$0")/.."
dir="${1:-backups}"
mkdir -p "$dir"
file="$dir/babytracker-$(date +%Y%m%d-%H%M%S).sql.gz"
umask 077
# A plain pipe hides the failure of its first command: check pg_dump's own status.
failed="$file.failed"
{ docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' || touch "$failed"; } | gzip > "$file"
if [ -e "$failed" ]; then
	rm -f "$file" "$failed"
	echo "backup: pg_dump failed (is the stack running?)" >&2
	exit 1
fi
echo "written $file"

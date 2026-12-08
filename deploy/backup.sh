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
docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' | gzip > "$file"
echo "written $file"

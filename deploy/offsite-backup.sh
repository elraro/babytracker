#!/bin/sh
# Encrypted copy of the database to a WebDAV folder off this server (e.g. Nextcloud).
#   ./deploy/offsite-backup.sh
#
# The dump is compressed and encrypted with age (https://age-encryption.org) for a public
# key; only the matching private key, kept on another machine, can read it. Nothing
# readable is written to disk here, and the WebDAV server only ever sees ciphertext.
#
# Settings, from the environment or else from .env (one VAR=value per line, unquoted):
#   BT_BACKUP_AGE_RECIPIENT     age public key, age1...
#   BT_BACKUP_WEBDAV_URL        folder URL; for Nextcloud
#                               https://HOST/remote.php/dav/files/USER/babytracker-backups
#   BT_BACKUP_WEBDAV_USER       login name
#   BT_BACKUP_WEBDAV_PASSWORD   for Nextcloud an app password (Settings > Security), never
#                               the account password; it can be revoked on its own
#   BT_BACKUP_KEEP_DAYS         copies older than this are deleted from the folder (30)
#
# Exits non-zero, with a message on stderr, if any step fails; prints the uploaded name
# on success. Never prints the password: it goes to curl in a private config file, not on
# the command line, where `ps` would show it. Needs: docker compose, age, curl, GNU date.
# Restoring is described in README.md, "Off-site copies".
set -eu
cd "$(dirname "$0")/.."

fail() {
	echo "offsite-backup: $*" >&2
	exit 1
}

# The value of $1 from the environment, or else its last assignment in .env. An inline
# comment starts with whitespace and "#", as for docker compose.
setting() {
	eval "current=\${$1:-}"
	if [ -n "$current" ]; then
		printf '%s' "$current"
	elif [ -f .env ]; then
		sed -n "s/^$1=//p" .env | tail -n 1 | sed 's/[[:space:]][[:space:]]*#.*$//; s/[[:space:]]*$//'
	fi
}

recipient=$(setting BT_BACKUP_AGE_RECIPIENT)
url=$(setting BT_BACKUP_WEBDAV_URL)
user=$(setting BT_BACKUP_WEBDAV_USER)
password=$(setting BT_BACKUP_WEBDAV_PASSWORD)
keep=$(setting BT_BACKUP_KEEP_DAYS)
keep=${keep:-30}

[ -n "$recipient" ] || fail "BT_BACKUP_AGE_RECIPIENT is not set"
case $recipient in age1*) ;; *) fail "BT_BACKUP_AGE_RECIPIENT must be an age public key (age1...)" ;; esac
[ -n "$url" ] || fail "BT_BACKUP_WEBDAV_URL is not set"
case $url in https://*) ;; http://127.0.0.1* | http://localhost*) ;; *) fail "BT_BACKUP_WEBDAV_URL must use https" ;; esac
[ -n "$user" ] && [ -n "$password" ] || fail "BT_BACKUP_WEBDAV_USER and BT_BACKUP_WEBDAV_PASSWORD must be set"
case $keep in '' | *[!0-9]*) fail "BT_BACKUP_KEEP_DAYS must be a number of days" ;; esac
command -v age >/dev/null || fail "age is not installed (apt install age)"
command -v curl >/dev/null || fail "curl is not installed"
url=${url%/}

umask 077
work=$(mktemp -d)
trap 'rm -rf "$work"' EXIT INT TERM

# curl reads the credentials from here; backslashes and quotes are escaped for its syntax.
escaped=$(printf '%s:%s' "$user" "$password" | sed 's/\\/\\\\/g; s/"/\\"/g')
printf 'user = "%s"\nsilent\nshow-error\nfail\n' "$escaped" >"$work/curl.conf"
dav() { curl -K "$work/curl.conf" "$@"; }

name="babytracker-$(date -u +%Y%m%d-%H%M%S).sql.gz.age"
file="$work/$name"

# pg_dump | gzip | age, without a readable copy on disk. A plain pipe hides the failure
# of its first command, so that one leaves a mark.
{ docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' || touch "$work/dump-failed"; } |
	gzip | age -r "$recipient" -o "$file" || fail "encrypting the dump failed"
[ ! -e "$work/dump-failed" ] || fail "pg_dump failed (is the stack running?)"
size=$(wc -c <"$file" | tr -d ' ')
[ "$size" -gt 200 ] || fail "the encrypted dump is suspiciously small ($size bytes)"

# The folder may already exist (405): that is fine.
code=$(dav -o /dev/null -w '%{http_code}' -X MKCOL "$url/" 2>/dev/null || true)
case $code in 201 | 405) ;; *) fail "cannot create or reach the folder $url (HTTP $code)" ;; esac

dav -T "$file" "$url/$name" -o /dev/null || fail "upload failed"
remote=$(dav -I "$url/$name" | tr -d '\r' | sed -n 's/^[Cc]ontent-[Ll]ength: *//p' | tail -n 1)
[ "$remote" = "$size" ] || fail "the uploaded copy has ${remote:-no} size, expected $size bytes"

# Retention: only names this script writes, dated before the cut-off, and never the one
# just uploaded.
cutoff=$(date -u -d "-$keep days" +%Y%m%d)
listing=$(dav -X PROPFIND -H 'Depth: 1' "$url/") || fail "cannot list $url to apply retention"
printf '%s\n' "$listing" | grep -o 'babytracker-[0-9]\{8\}-[0-9]\{6\}\.sql\.gz\.age' | sort -u |
	while read -r old; do
		day=$(printf '%s' "$old" | cut -c13-20)
		if [ "$old" != "$name" ] && [ "$day" -lt "$cutoff" ]; then
			dav -X DELETE "$url/$old" -o /dev/null || fail "could not delete $old"
			echo "deleted $old"
		fi
	done

echo "uploaded $name ($size bytes)"

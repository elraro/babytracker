# Baby Tracker

A private, offline-first baby tracker for a single family: bottles, diapers,
sleep, measurements, deterministic statistics, a next-nap estimate, and optional
AI explanations.

- **Android app** — Kotlin, Jetpack Compose, Room. Works without a connection.
- **Server** — one Go binary with a REST API.
- **Database** — PostgreSQL.

No public registration, no social features, no ads, no analytics.

## Status

| Phase | Scope | State |
|---|---|---|
| 0 | Repository bootstrap | done |
| 1 | Architecture | done (approved 2026-10-08) |
| 2 | Backend foundation | done |
| 3 | Android foundation | done |
| 4 | Core tracking | done |
| 5 | Synchronization | done |
| 6 | Statistics | done |
| 7 | Sleep prediction | done |
| 8 | AI | done |
| 9 | Polish | done |

Known gaps and things not yet verified (Docker stack, a real AI provider, the
signed release on a phone) are listed in
[docs/ARCHITECTURE.md §12](docs/ARCHITECTURE.md#12-known-gaps).

## Documentation

Start with [AGENTS.md](AGENTS.md) (project rules), then:

- [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md) — overview and open decisions
- [docs/DATABASE.md](docs/DATABASE.md)
- [docs/API.md](docs/API.md)
- [docs/SYNC.md](docs/SYNC.md)
- [docs/STATISTICS.md](docs/STATISTICS.md)
- [docs/AI.md](docs/AI.md)

## Layout

```
android/    Android app (app/) and the pure-Kotlin statistics engine (stats/)
testdata/   Golden fixtures shared by the Go and Kotlin statistics engines
server/     Go API
deploy/     Reverse proxy and operations files
docs/       Design documents
```

## Development prerequisites

- Go (current stable) and Docker with Compose — for the server
- JDK and the Android SDK (platform 35) — for the app

## Running the server

```sh
cp .env.example .env          # set POSTGRES_PASSWORD (also inside BT_DATABASE_URL) and BT_JWT_SIGNING_KEY
docker compose up -d          # PostgreSQL + API on http://127.0.0.1:8080
```

There is no sign-up. Create the family and its first parent from the server:

```sh
docker compose exec api /babytracker admin create-family \
    -name "Our family" -timezone Europe/Madrid -email you@example.com -display-name "You"
```

This prints a one-time code with which that parent chooses a password in the app.
The second parent is invited from inside the app (Settings → Invite the other parent). A forgotten password is reset with
`admin reset-password -email …`.

To take somebody's access away — a phone in the wrong hands, a separation — first sign their
phones out in the app (Settings → Account → Signed-in devices) and change the password if they
may know it; both also cancel any invitation code that is still pending. If they have an
account of their own, remove it from the server:

```sh
docker compose exec api /babytracker admin list-members
docker compose exec api /babytracker admin remove-member -email them@example.com
docker compose exec api /babytracker admin restore-member -email them@example.com   # undo
```

A phone that is syncing at that moment can go on for up to 15 minutes, and what is already
stored on it stays there.

### Optional: AI explanations

Set `BT_AI_PROVIDER` (and the variables next to it in `.env.example`) to let the app
explain the statistics in words. Leave it empty and the feature does not exist. Even
when configured, nothing is sent to the provider until a parent switches it on in
Settings, and what is sent is a summary of statistics — never names, notes or
individual records. With `ollama` the model runs on your own machine. See
[docs/AI.md](docs/AI.md).

For HTTPS, point a DNS name at the host, set `BT_PUBLIC_HOSTNAME`, and start with
`docker compose --profile proxy up -d`. With a proxy of your own, check that it sends
`X-Forwarded-For` and see `BT_TRUSTED_PROXIES` in `.env.example`.

### Updating

Update the server before the phones: a newer app can record things (breastfeeds,
medicines…) that an older server refuses, and a refused change stays on the phone marked
as failed. The CI publishes the server image on every push to `main`, and once a week so
that it has the latest security fixes of Go:

```sh
git pull                                        # docker-compose.yml itself may have changed
docker compose pull && docker compose up -d     # migrations run when the API starts
```

If `docker compose pull` says `api Skipped - No image to be pulled`, your `docker-compose.yml`
is from before 27 December 2026 and its API has never been updated that way: `git pull` first.
To run your own changes instead of the published image, use `docker compose build --pull api`.

Then install the new app on both phones. To publish one, push a version tag
(`git tag v0.2.0 && git push origin v0.2.0`): CI builds the signed APK and attaches it to a
GitHub Release with its SHA-256. In the app, Settings → Updates → *Tell me about new
versions* (off by default) checks once a day and notifies when there is a newer one. A phone still on the old app keeps working; it
hides records it does not understand and shows them once it is updated.

### Backups

From the directory with `docker-compose.yml`, while the stack is running:

```sh
./deploy/backup.sh            # writes backups/babytracker-YYYYMMDD-HHMMSS.sql.gz
```

which is the same as:

```sh
mkdir -p backups
docker compose exec -T db sh -c 'pg_dump -U "$POSTGRES_USER" "$POSTGRES_DB"' \
    | gzip > backups/babytracker-$(date +%Y%m%d-%H%M%S).sql.gz
```

The file holds every record of every family: keep it private and off this repository
(`backups/` is git-ignored), and copy it to another machine. To make one every night at
03:00, add to the host's crontab (`crontab -e`):

```
0 3 * * * cd /path/to/babytracker && ./deploy/backup.sh >/dev/null
```

To restore, stop the API, replace the database with the backup, and start the API again:

```sh
docker compose stop api
docker compose exec -T db sh -c 'dropdb -U "$POSTGRES_USER" "$POSTGRES_DB" && createdb -U "$POSTGRES_USER" "$POSTGRES_DB"'
gunzip -c backups/babytracker-YYYYMMDD-HHMMSS.sql.gz \
    | docker compose exec -T db sh -c 'psql -q -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" "$POSTGRES_DB"'
# Tell the phones that history changed, so they re-upload what only they have (docs/SYNC.md §3).
docker compose exec -T db sh -c 'psql -U "$POSTGRES_USER" "$POSTGRES_DB" -c "UPDATE families SET sync_epoch = gen_random_uuid()"'
docker compose start api
```

### Off-site copies (encrypted, to Nextcloud or any WebDAV)

A backup on the same disk as the database is lost with it. `deploy/offsite-backup.sh`
dumps the database, compresses it, encrypts it with [age](https://age-encryption.org) for
a public key, uploads it to a WebDAV folder, checks the uploaded size and deletes copies
older than `BT_BACKUP_KEEP_DAYS`. Nothing readable touches the disk or the cloud: the
WebDAV server only stores ciphertext, and only the private key can open it.

1. On **another machine** (your laptop), make the key pair and keep the private key safe
   (a password manager, plus a printed copy). Without it no backup can be restored.

   ```sh
   age-keygen -o babytracker-backup.key     # prints "Public key: age1..."
   ```

2. In Nextcloud, create an **app password** (Settings → Security → Devices & sessions) just
   for this; it can be revoked without touching your account password.
3. On the server, `apt install age`, then fill the `BT_BACKUP_*` lines in `.env` (see
   `.env.example`) with the public key, the folder URL
   (`https://HOST/remote.php/dav/files/USER/babytracker-backups`), the user and the app
   password, and try it:

   ```sh
   ./deploy/offsite-backup.sh    # "uploaded babytracker-YYYYMMDD-HHMMSS.sql.gz.age (N bytes)"
   ```

4. Every night at 03:30, mailing cron's output only when it fails:

   ```
   30 3 * * * cd /path/to/babytracker && ./deploy/offsite-backup.sh >/dev/null
   ```

The password is passed to curl in a private temporary file, never on the command line.
The script stops with a message and a non-zero exit status if any step fails, so cron
reports it.

To restore, download a copy and decrypt it on the machine that has the key, then load it
as in [Backups](#backups) (stop the API, recreate the database, load, change the sync
epoch):

```sh
curl -u USER -o copy.sql.gz.age 'https://HOST/remote.php/dav/files/USER/babytracker-backups/babytracker-YYYYMMDD-HHMMSS.sql.gz.age'
age -d -i babytracker-backup.key copy.sql.gz.age > babytracker-restore.sql.gz
# copy babytracker-restore.sql.gz to the server and use it as the .sql.gz in "Backups"
```

## Developing the server

```sh
cd server
export BT_TEST_DATABASE_URL='postgres://babytracker:change-me@localhost:5432/postgres?sslmode=disable'
make check                    # format, vet, staticcheck, sqlc diff, tests (race), build
```

Database tests create and drop their own databases on that server; without the
variable they are skipped.

## Developing the app

```sh
cd android
echo "sdk.dir=$HOME/Android/Sdk" > local.properties    # or set ANDROID_HOME
./gradlew ktlintCheck detekt lint test assembleDebug
```

The debug build accepts a plain `http://` server address (for example
`http://10.0.2.2:8080` from the emulator); the release build only accepts HTTPS.

# Architecture

> **Status: APPROVED 2026-10-08.** The server (Phase 2), the Android foundation (Phase 3) and local tracking
> (Phase 4), synchronization (Phase 5), statistics (Phase 6), the next-sleep
> estimate (Phase 7), optional AI explanations (Phase 8) and the polish pass (Phase 9)
> are implemented. §12 lists what is known to be missing or unverified.
> Section 10 records the decisions that were taken.

## 1. Guiding principle

```
Raw events  →  Deterministic statistics  →  Predictions / patterns  →  AI interpretation
```

Each layer only reads from the layers to its left. Events in the database are the
only source of truth. Statistics are reproducible pure functions of events. The AI
receives statistics and returns prose; it never produces a number the app displays
as a fact.

## 2. System overview

```
┌──────────────── Android device (one per parent) ────────────────┐
│  Compose UI ─ ViewModel ─ Repository ─┬─ Room (source of truth  │
│                                       │   for the UI)           │
│                         Stats engine ─┘                         │
│                         Sync engine ── pending_mutations queue  │
└───────────────────────────────┬─────────────────────────────────┘
                                │ HTTPS, JSON, /api/v1
┌───────────────────────────────▼─────────────────────────────────┐
│  Go API (single binary, stateless)                              │
│  http → auth middleware → handlers → services → store (pgx)     │
│  services: auth · sync · stats · ai                             │
└───────────────┬──────────────────────────────┬──────────────────┘
                │                              │ only if AI enabled
         PostgreSQL 17                  AI provider (Anthropic /
                                        OpenAI-compatible / Ollama)
```

- The Android UI reads and writes **only** Room. Network is never on the path of a
  user action.
- The sync engine is the only component that talks to the sync endpoints.
- The server is one Go process. All state (including refresh tokens and the
  idempotency log) lives in PostgreSQL; the only in-memory state is the auth rate
  limiter, which is acceptable for a single-instance deployment.

## 3. Tenancy and privacy model

```
Family 1 ──< User >── Device
   │
   └──< Baby ──< Event
```

- A user belongs to exactly **one** family. All members are equal (no roles in v1).
- Every syncable row carries `family_id`. Every query in the store layer takes
  `family_id` as a mandatory argument taken from the verified access token, never
  from the request body or URL.
- A resource belonging to another family returns `404`, not `403`, so IDs cannot
  be probed.
- No public registration. Families are created by the server operator through a
  CLI command; additional parents join through a single-use invite code
  (see [API.md](API.md) §2).
- No analytics SDKs, no crash-reporting SDKs, no push provider (FCM) in v1.
- The phone talks only to the family's server, with one opt-in exception: the update check
  (§5 *Update check*, D13), which asks GitHub for the latest release and sends nothing else.

## 4. Backend

| Concern | Choice | Why |
|---|---|---|
| Language | Go (current stable) | Required. |
| HTTP | `net/http` with the Go 1.22+ pattern router | Method + path patterns are built in; no framework needed. |
| DB access | `pgx/v5` + `sqlc` | SQL stays explicit and parameterized; generated typed code, no ORM magic. |
| Migrations | `goose`, SQL files embedded in the binary, run on startup | One artifact to deploy; `migrate` subcommand for manual control. |
| Config | Environment variables (`BT_*`), validated at startup | Required. Fail fast on missing secrets. |
| Logging | `log/slog`, JSON in production | Structured; request ID, user/family IDs only. Never bodies, tokens, names, notes. |
| Password hashing | Argon2id (OWASP parameters), PHC string format | Current recommendation; parameters stored per hash so they can be raised. |
| Tokens | 15 min JWT access token (HS256) + opaque rotating refresh token | See §6. |
| Tests | `go test`; DB tests against a real PostgreSQL via `BT_TEST_DATABASE_URL` | No mocks for SQL: sync and isolation bugs live in the queries. |
| Lint | `go vet`, `staticcheck`, `gofmt` | |

Package layout (`server/`):

```
cmd/babytracker/        main: serve | migrate | admin (create-family, reset-password, list-, remove-, restore-member)
internal/config/        env parsing + validation
internal/httpapi/       router, middleware (auth, request id, logging, rate limit), handlers, DTOs
internal/auth/          hashing, tokens, invites
internal/syncsvc/       push (mutation application) and pull (change feed)
internal/apperr/        error type with the stable codes of API.md
internal/testutil/      throwaway PostgreSQL database per test
internal/stats/         (Phase 6) pure functions over []Event — no DB, no clock, no I/O
internal/predict/       next-sleep estimate — pure, depends on stats
internal/ai/            Provider interface, Anthropic and OpenAI-compatible providers,
                        context builder, prompt, answer validation, service
internal/store/         sqlc-generated queries + thin transaction helpers
migrations/             goose SQL
```

`stats` and `predict` take events, a time zone, and an explicit "now" as arguments.
That is what makes them deterministic and testable.

## 5. Android

| Concern | Choice | Why |
|---|---|---|
| UI | Jetpack Compose, Material 3, Navigation Compose | Required. Dynamic color on Android 12+, fixed palette below. |
| DI | Hilt | Standard, integrates with ViewModel and WorkManager. |
| Local DB | Room (KSP) | Required. Flows drive the UI. |
| Network | Retrofit + OkHttp + kotlinx.serialization | Mature; OkHttp authenticator handles token refresh. |
| Background | WorkManager | Sync with network constraint and backoff. |
| Settings | DataStore (Preferences) | Language is handled by the platform, see §8. |
| Token storage | DataStore, values encrypted with an Android Keystore AES-GCM key | `security-crypto` is deprecated; this is the same mechanism without the dependency. |
| Export | Settings → *Your data* → *Export all records* (`domain/EventsCsv.kt`) | Every live record of the baby as RFC 4180 CSV, built from Room on the phone, written to `cache/shared/` and offered through the share sheet (`ui/common/SharedFiles.kt`, the same `FileProvider` as the chart image). The first seven columns match `tools/sleep-chart/export.sh`, so the chart script reads it; local times are in each event's recorded zone, instants also in UTC. Notes are included (the screen says so) and a note starting with `= + - @` is prefixed with `'` so spreadsheets do not run it as a formula. |
| Import | Settings → *Your data* → *Import records from a file* (`domain/EventsCsvReader.kt`, `EventRepository.import`) | Reads a file made by *Export* (columns by header name; instants from `started_at`/`ended_at`; the `'` added before formula-like text is removed) through the system file picker, at most 20 MB. Every record gets a new ID and is written like a typed one: validated, sleep overlaps refused, stored with its queued creation, all in one Room transaction, then one sync request. A record with the same type and start, to the second, as one already on the phone (or earlier in the file) is skipped, so importing a file twice adds nothing; on the other parent's phone it adds
nothing once the first import has synced there (two imports made offline on two phones
duplicate the records, to be deleted by hand). The screen reports how many were added, already there, or unusable. For moving a family's history to a new server; not a backup of the server (that is `deploy/`). |
| Paediatrician report | Statistics → *Report for the paediatrician (PDF)* (`ui/stats/PediatricianReport.kt`, `ReportPdf.kt`) | An A4 PDF made on the phone with Android's `PdfDocument` (no library): the period, age and sex, the averages of the selected range exactly as the statistics engine reports them ("not enough data" stays so), the last 12 measurements and their WHO percentiles, and every vaccine and milestone recorded (date and name; up to 40 each). No baby's name, no notes, no other event list. Pages break as needed. Written to `cache/shared/` and offered through the share sheet like the CSV; nothing leaves the phone unless the user picks an app. |
| Charts | Compose `Canvas` bar charts (`ui/stats/BarChart.kt`) | The statistics only need single-series bars; a chart library would be the largest dependency in the app for that. Each chart is one screen-reader element with a text summary; tapping or dragging across a chart shows the touched bar's label and value in its header. The Sleep, Feeding and Diapers cards open *Day by day* (`ui/stats/SleepChartScreen.kt`) in the matching view: every day since the first record as a 24-hour row, newest first, grouped by months of age. *Sleep* shows sleep, time awake between sleeps and bottles as dots; *Bottles* shows each bottle as a bar as tall as its share of the largest bottle on the chart, with the day's ml; *Diapers* shows wet on the upper half of the row and dirty on the lower half (so kind is told by position, not only colour), with the day's count. Its layout (`domain/SleepChart.kt`) draws records and computes no new statistic: sleeps are merged as in STATISTICS.md §6, gaps over 16 h are left blank (§7), positions are wall-clock time in the phone's zone, durations real time. Each row is one screen-reader element with the day's totals. Its share button draws the whole chart in the current view (up to 366 days) with Android `Canvas` in the colours and language on screen (`ui/stats/SleepChartImage.kt`), writes it to `cache/shared/` and opens the system share sheet through a `FileProvider` limited to that folder; nothing leaves the phone unless the user picks an app. |
| Min / target / compile SDK | 26 / 36 / 37 | 26 gives `java.time` without desugaring; current AndroidX requires compiling against 37. |
| Application ID | `eu.elraro.babytracker` | Change before a first release if another ID is wanted; it cannot change afterwards. |
| Build | Gradle 9.8 wrapper, AGP 9.4 (built-in Kotlin), versions in `gradle/libs.versions.toml`; compiles with a JDK 21 toolchain | |
| Tests | JUnit, Turbine, Room in-memory, MockWebServer, Robolectric where a Context is needed | |
| Lint | Android Lint with warnings as errors (hard-coded text, missing/extra translation, plural candidates), detekt, ktlint; Kotlin warnings are errors | |

Gradle modules:

```
android/
  app/      UI, ViewModels, repositories, Room, sync, DI
  stats/    pure Kotlin/JVM: statistics and the next-sleep estimate. No Android imports.
```

Two modules, not twenty. `stats` is separate only because the compiler then
enforces that it stays pure, and its tests run in milliseconds on the JVM.

Layering inside `app` (package by feature under `ui/`, shared `data/` and `domain/`):

```
ui/<feature>/      Screen composables + ViewModel (StateFlow<UiState>); ui/common for shared pieces
domain/            Pure Kotlin: Event and its validation, SleepRules (nap/night),
                   Timeline (rows from events), Ids (UUIDv7), TimeSource (clock + zone)
data/local/        Room entities, DAOs
data/remote/       Retrofit API, DTOs, ApiResult, interceptors, token authenticator
data/session/      SessionStore (DataStore) and the Keystore cipher for tokens
data/repository/   AuthRepository, EventRepository, BabyRepository, mutation building
data/sync/         SyncEngine (push, pull, rebase, recovery), Coalescer, SyncScheduler
                   (WorkManager), SyncMonitor (status for the UI)
di/                Hilt modules
```

A ViewModel calls a repository directly. There are no use-case classes: the rules
that need them (validation, sleep overlap, suggested sleep kind) are pure functions in
`domain/` that `EventRepository` applies inside its write transaction, so no caller
can skip them.

### Session and network

- The server address is typed at sign-in, so Retrofit is built against a placeholder and
  an interceptor resolves the real base URL per request.
- Network calls return `ApiResult` (`Ok` / `Failure(Server(code) | Network | Unexpected)`);
  exceptions do not cross the data layer. The UI maps codes to string resources.
- A 401 triggers one token refresh, shared by calls failing together. The refresh is
  executed synchronously inside the authenticator: an enqueued call would wait for an
  OkHttp per-host slot held by the very calls waiting for it (deadlock, covered by a test).
- If the server rejects the refresh token the session *expires*: tokens are removed,
  local data and the account identity stay, and the login screen explains what happened.
- Explicit sign-out deletes all local data. Signing in as a different family also
  wipes the previous family's local data before the new session is stored.
- Android backup and device transfer are disabled: the server is the copy, and tokens
  are bound to the device's Keystore.

### Write path (every user action)

1. Repository opens one Room transaction: write the entity, append a row to
   `pending_mutations`.
2. Room Flow re-emits; the UI updates. This is the end of the user-visible action.
3. Repository asks the sync engine to run "soon" (debounced unique work).

### Tracking screen (Phase 4)

- **Today** shows the latest feed, diaper and sleep state with one action each, then
  the day's timeline, newest first, with a type filter and previous/next day.
  A bottle or diaper is two taps (action, then amount or kind); sleep and wake are one. The bottle and
  diaper sheets also offer *Now · 5 · 10 · 15 min ago* (Now is preselected), for a record
  made a moment late without opening the full form.
- The summary cards always describe *now*; only the timeline follows the day being browsed.
- A sleep session is one row in the database and two rows in the timeline (fell asleep,
  woke up), each on the day it happened.
- Tapping a row opens the editor (time, details, notes, delete). Delete is undoable
  from the snackbar.
- The first run asks for the baby's name and date of birth.
- A *Breastfeeding* card under the bottle card: *Left* / *Right* start a timed feed (the
  side opposite to the last one is the filled button); while it runs, *Switch side* ends
  it and starts the other side at the same instant (one record per side), *Finish* ends
  it. A past feed is added from the card.
- How each baby is fed (Settings → Baby → *Feeding*: breast milk, mixed, formula; synced,
  `babies.feeding`, not given = mixed) chooses the feeding cards: formula hides the
  breastfeeding card and its filter chip, breast milk hides the bottle card and its chip.
  What is hidden is listed first under *More…* (a bottle there opens the quick amounts), a
  breastfeed still running stays on screen until it is finished, and records already made
  are always shown and counted.
- Under the cards, three smaller buttons: *Measurement* (weight, height, head
  circumference; comma or point decimals), *Medicine* and *More…*, a sheet with
  temperature, food, milestone, vaccine and note. Medicines, foods, milestones and
  vaccines offer the names used before as one-tap choices; a food's first time is marked
  on its row (derived: the earliest record with that name). All are edited like any event.
- Sleep records that overlap another one — possible only when two phones recorded the
  same sleep offline — carry a red line asking to correct one of them.
- Settings holds the baby's profile (name, date of birth, notes), language, sync status,
  notifications and reminders, the AI consent switch and the account. Statistics ends with a growth card (latest
  values, change since the previous weighing, weight bars, and the WHO percentile of each
  latest value once the baby's sex is given in the profile; STATISTICS.md §10).

### Night colours

Settings → Display → *Night colours*: off (default), automatic from 21:00 to 07:00 local
time (checked every minute), or always. A separate palette in `ui/theme/Theme.kt`: black,
dim warm amber, no large bright areas, text at a contrast of at least 4.5:1, and light
system-bar icons. Per phone (`DisplaySettingsStore`, not synced, kept on sign-out like the
language). The widget and notifications keep the system's colours.

### App lock

Settings → Display → *Lock with fingerprint or screen lock*, off by default and per phone
(`DisplaySettingsStore`). Uses `androidx.biometric` with `BIOMETRIC_WEAK | DEVICE_CREDENTIAL`,
so the phone's PIN or pattern always works as an alternative. Turning it on asks once, so
nobody can lock the owner out; without a screen lock on the phone it cannot be turned on,
and if the screen lock is removed later the app opens unlocked (there is nothing to ask for).
The app is locked when its process starts and when it comes back after a minute or more in
the background (`AppLock`); the system's PIN screen does not count as leaving. While the lock
is on, the recent-apps preview is hidden; before Android 13 that is only possible by
forbidding screenshots of the app altogether (`keepOutOfRecents`). By decision, the widget, the Quick
Settings tile and the notifications are not affected. Nothing is encrypted by it: it keeps
the screens from casual eyes, it does not protect the data on the phone.

### Update check

Settings → Updates → *Tell me about new versions*, off by default and per phone
(`UpdateStore`). When on, a WorkManager job (`UpdateWorker`, daily, needs a connection) asks
`https://api.github.com/repos/<UPDATE_REPOSITORY>/releases/latest` with its own HTTP client:
no token, no cookie, no family data, a generic User-Agent; GitHub sees the phone's address.
Only a version-shaped `tag_name` (`v1.2.3`) is used; the link the app opens is built from
it, never taken from the response. A newer version than `BuildConfig.VERSION_NAME` posts one
low-importance notification per release (channel *New versions*) and shows a line in
Settings. The app never downloads or installs anything itself: the user opens the release
page and installs the APK. Turning the check off cancels the jobs. Only an unreachable
GitHub or a 5xx is retried (WorkManager back-off); a 404 (nothing published yet) or an
unusable answer waits for the next daily run.

Releases come from CI: pushing a tag `vX.Y.Z` builds the signed APK with
`versionName = X.Y.Z` (the `v` is dropped) and publishes it as a GitHub Release with its SHA-256 (§11).

### Outside the app (`surfaces/`)

Everything here reads Room through `SurfaceSource` (the baby shown on this phone, as on
Today; medicine reminders for any baby they were set for) and writes
only through `EventRepository`. `Surfaces`, started by the `Application`, follows that state
while the process lives (debounced 300 ms), so a change from this phone or from sync
refreshes all of them; the process also starts for the periodic sync, the widget's
30-minute update, a button and after a restart (`RestartReceiver`).

- **Launcher shortcuts** (long-press the icon): Bottle, Diaper, Sleep/wake. Published from
  code, because the staging build has another package. They open Today with the bottle or
  diaper choices, or start/end the sleep — the same taps as in the app. They enter through
  the activity-alias `QuickLaunchActivity`, which is not exported: `MainActivity` has to be,
  so an action sent to it directly, by any other app, is ignored (`QuickLaunch.of`).
- **Quick Settings tile** *Baby asleep*: on while a sleep is open; tapping starts or ends it.
- **Home-screen widget** (`RemoteViews`, no Glance): last bottle, last diaper, asleep/awake
  since, the next-sleep window when the estimate is `ok`; buttons Bottle and Diaper open the
  app's choices, Sleep/Wake acts directly. Theme colours from resources (system dynamic
  colours on Android 12+), light and dark.
- **Notifications** (local only, decision D11), each off until turned on in Settings, per
  phone (not synced; signing out turns them off). Turning one on asks for the Android 13+
  permission.
  - *While asleep*: silent ongoing notification with the elapsed time and *Woke up*. It
    shows no name or notes, so it is visible on the lock screen.
  - *Bottle reminder*: 2–4 h after the last bottle, whoever logged it.
  - *Sleep reminder*: when the estimated next-sleep window opens (status `ok` only), worded
    as an estimate.
  - *Medicine reminders* (up to five, e.g. vitamin D): daily at a local time of day, for a
    medicine name, unless a medicine of that name (compared without case or surrounding
    spaces) is already recorded that local day, by either parent. *Given* records it now with
    the dose it was last recorded with, through `EventRepository`. Stored with the baby's id
    in this phone's settings: each parent sets their own; they are not synced.
  Reminders use inexact `AlarmManager` alarms (no exact-alarm permission; Doze may delay
  them a few minutes), are planned again after every change and after every alarm (so that
  tomorrow's dose has its alarm), and are checked again when they go off
  (`ReminderPlan.stillDue`): bottle and sleep reminders never while the baby is asleep, not
  after the other parent logged a bottle, not more than an hour late; a medicine reminder
  also during a nap, up to six hours late. The time of day follows the phone's current zone
  with calendar arithmetic (a time skipped by the spring clock change moves forward with it).

Text outside the app follows the language chosen in Settings (`AppText`, also before
Android 13). Because the app switches language itself, app-bundle language splits are off.

### Sync triggers

App foreground · after any local write · every 30 s while the app is in the
foreground · WorkManager periodic (15 min, network required) · pull-to-refresh.
No push notifications: the second parent sees a change within 30 s if their app
is open, or on next open.

## 6. Authentication

- **Login**: email + password + device descriptor → access token + refresh token.
- **Access token**: JWT, 15 min, claims `sub` (user), `fam`, `dev`, `exp`. Verified
  without a DB round trip.
- **Refresh token**: 256-bit random, stored only as SHA-256 hash, bound to a device,
  90-day sliding expiry, **rotated on every use**.
  - Reuse of an already-rotated token revokes the whole chain for that device
    (stolen-token detection)...
  - ...except within a 60 s grace window, where another successor is issued.
    Without this, a refresh whose response is lost on a bad connection would log
    the parent out.
- **Logout** revokes the device's chain. **Password change** revokes all other
  devices. A device list in Settings allows revoking a lost phone. Revocation stops
  refresh immediately; an access token already issued stays valid until it expires
  (≤ 15 min), which is the price of verifying access tokens without a database lookup.
  Such a token can read and record, but nothing that outlives it: creating invitations,
  changing the password and signing devices out check the session in the database
  (`auth.Service.requireSignedIn`).
- **Shutting somebody out** (revoking a device, changing the password, removing a member)
  also cancels the family's pending invitation codes. Everything that changes who has
  access takes the family's row lock first, so an invitation cannot slip in between.
- A device ID is bound to the family that first signed in with it.
- **Rate limiting**: login, refresh and invite redemption are limited per IP and
  per e-mail, and password changes per user (API.md §8); failed logins use a constant-time
  comparison path whether or not the e-mail exists. The limiter's memory is bounded, and
  passwords are hashed outside database transactions, a few at a time.
- **Removing a member**: `babytracker admin remove-member --email …` signs the user out
  everywhere and refuses further sign-ins; `restore-member` undoes it, `list-members` shows
  everybody. What they recorded stays. It is an operator command, not a button: members have
  no roles, so in the app the person being removed could remove the others first.
- **Provisioning**: `babytracker admin create-family --name … --email …` creates
  the family and first user and prints a one-time password-setup code (valid 7 days).
  `babytracker admin reset-password --email …` issues a new one for an existing user. Other
  parents: an authenticated member generates an invite code (single use, 48 h),
  the new parent redeems it in the app and chooses their own password.
- **Account in the app** (Settings → Account, `ui/settings/AccountViewModel.kt`), online
  only like invites: *Signed-in devices* lists the family's devices that are not revoked
  (`GET /devices`; this phone first) and signs one out (`DELETE /devices/{id}`); signing
  this phone out is the same as *Sign out* and clears local data. *Change password* asks
  for the current one and the new one twice (10–128 characters, checked on the phone and
  on the server); the server revokes the user's other devices. A `401 invalid_credentials`
  from that call is about the password, so the token authenticator does not refresh on it.

## 7. Time

| What | Representation |
|---|---|
| Instants (`started_at`, `ended_at`, `created_at`, …) | UTC (`timestamptz` / epoch millis in Room / RFC 3339 `Z` on the wire) |
| Where the event happened | `timezone` column: IANA zone ID of the device when the event was recorded (e.g. `Europe/Madrid`) |
| Dates without time (date of birth) | `date`, no zone |

- **Display**: always the device's current zone and the selected locale.
- **Statistics by day**: a "day" is a local calendar day in a *reporting zone*
  (the device zone on Android; the `tz` query parameter on the server, defaulting
  to the family's zone). Day boundaries come from zone rules, so DST days are 23 h
  or 25 h long and are handled without special cases.
- **Time-of-day analysis** (nap start time, feed distribution) uses each event's
  *own* `timezone`, so a trip abroad does not smear the pattern.
- **Midnight**: a sleep session is one row with two instants. Per-day totals clip
  the interval to each day; nothing is stored per day.
- **Clock skew**: `started_at` is what the parent saw on their phone and is never
  rewritten. Ordering of concurrent edits uses the server sequence, never client
  clocks. Every response carries `server_time`; if the device differs by more than
  2 minutes the app shows a localized warning suggesting automatic time be enabled.

## 8. Localization

- English is the default (`res/values/strings.xml`); Spanish is complete
  (`res/values-es/strings.xml`). Lint treats `HardcodedText`, `MissingTranslation`
  and `ExtraTranslation` as errors, so an untranslated string fails the build.
- Language selection uses per-app locales (`AppCompatDelegate.setApplicationLocales`
  with `locales_config.xml`): *System default* / *English* / *Español*. The platform
  persists the choice and it also appears in the system's per-app language settings
  on Android 13+.
- Plurals use `<plurals>`; sentences with values use positional format arguments
  (`%1$s`). No string concatenation, no sentence fragments.
- Dates, times and numbers are formatted with `java.time` / `NumberFormat` for the
  current locale and the device's 12/24 h preference. Durations have their own
  resources (`1 h 32 min` / `1 h 32 min`), not hand-built strings.
- **The server never returns user-facing text.** Errors are stable codes
  (`invalid_credentials`, `invite_expired`, …) that the app maps to string resources.
  The only exception is AI output, which is generated in the locale the app requests.
- Units are metric (ml, kg, cm) in v1.

## 9. Security checklist (enforced by tests where marked ✔)

- ✔ Every endpoint except login / refresh / invite redemption / health requires a valid access token.
- ✔ Cross-family access to any resource ID returns 404 (one test per endpoint).
- ✔ Sync push cannot write to a baby of another family, and cannot change `family_id`.
- ✔ Replayed mutations do not create duplicates.
- All SQL is parameterized (sqlc); request bodies are size-limited and validated.
- TLS terminates at the reverse proxy (Caddy, optional compose profile). The Android
  release build forbids cleartext traffic; the debug and staging builds allow it, for a
  development server on the same machine or network (§11), and are never distributed.
- ✔ A session that ended (revoked, signed out, password changed, member removed) cannot
  create invitations, change the password or sign devices out with its last access token.
- ✔ The server's memory does not grow with what unauthenticated clients send.
- Secrets only from the environment. `.env` is git-ignored.
- AI calls happen only if the operator configured a provider **and** the family
  enabled AI. See [AI.md](AI.md).

## 10. Decisions

All recommendations below were **approved on 2026-10-08**. The alternatives are kept
for the record.

| # | Question | Recommendation | Main alternative |
|---|---|---|---|
| D1 | Where are statistics computed? Offline-first says on the device; "the backend builds the AI context" says on the server. | **Both**: Go engine (canonical for API + AI) and Kotlin engine (offline display), kept identical by shared golden fixtures in `testdata/stats/` that both test suites must pass. | Server only; the app caches the last result and shows only simple "today" figures offline. Half the work, but statistics and the nap prediction go stale offline. |
| D2 | One `events` table or one table per event type? | **One table**, `type` discriminator, typed nullable columns, CHECK constraints per type. One timeline query, one sync stream. | Table per type (more joins, N sync streams) or JSONB payload (no constraints). |
| D3 | REST CRUD for events *and* a sync endpoint? | **All writes go through `POST /sync/push`** (batched, idempotent mutations). REST keeps read-only `GET` endpoints. One write path to secure and test. | Classic `POST/PUT/DELETE /events` plus sync: two write paths with separate idempotency logic. |
| D4 | Conflict resolution | **Field-level last-writer-wins in server arrival order; delete wins over update.** Mutations carry only changed fields. | Whole-row LWW (simpler, loses the other parent's edit to a different field). |
| D5 | Overlapping sleep sessions | Device **blocks** overlaps it can see. Overlaps created by two offline devices are **accepted** by the server, flagged in the timeline for review, and statistics use the union of intervals so nothing is double-counted. | Server rejects overlaps — would discard data a parent recorded offline. |
| D6 | Nap vs. night | Auto-suggested from local start time (19:00–06:00 → night), always editable. | Always ask (extra tap at 3 a.m.). |
| D7 | Feeding scope: only bottles are specified. | Implement **bottle** only, with an optional `milk_kind` (formula / breast milk / mixed). The schema leaves room for a `breastfeed` type later. | Add breastfeeding (side + duration) now. |
| D8 | Multiple babies | Model and API support several; UI shows a baby switcher only when there is more than one. Implemented 2026-12-09: the baby shown is chosen **per phone** (`BabySelection`, not synced; the oldest until one is chosen) with chips at the top of Today; Settings → Baby edits the baby shown and can add another, which becomes the one shown. Everything that is "for the baby" follows the choice: screens, statistics, report, export, import, widget, tile, notifications and reminders (medicine reminders keep the baby they were set for). | Single baby hard-coded. |
| D9 | AI on/off scope | **Family-level** setting stored on the server, off by default, changeable only online. The data is the family's, so consent is too. | Per-user or per-device toggle. |
| D10 | Server URL | Entered on the login screen (self-hosted), with a build-time default. | Compiled in only. |
| D11 | Notifications | The spec lists them under localization but defines none. **Local only**, each off by default and chosen per phone: sleep in progress, bottle reminder, next-sleep window, daily medicine reminders (§5 *Outside the app*). No push service. | Push from the server (needs FCM; rejected by §12 of AGENTS.md). |
| D12 | Realtime between phones | 30 s foreground polling, no FCM. | Server-sent events later if polling feels slow. |
| D13 | Telling parents about a new app version (approved 2026-12-08) | CI publishes signed APKs as GitHub Releases on version tags; the app has an **opt-in**, per-phone daily check against the GitHub releases API and only links to the release page. | No check (parents watch the repository), or an F-Droid repository. |

## 11. Build variants (Android)

| Variant | Minified | Plain HTTP servers | Use |
|---|---|---|---|
| `debug` | no | accepted | development |
| `staging` | yes (R8) | accepted | checking the shrunk app against a local server; debug-signed, separate application ID suffix `.staging`; never distribute |
| `release` | yes (R8) | refused: HTTPS only | what you install; the only APK CI builds |

**Release signing.** The release key is a PKCS12 keystore (alias `babytracker`, RSA 4096,
`CN=BabyTracker`, certificate SHA-256 `39:D1:8E:09:…:C3:AE`) kept outside the repository by
the maintainer, with a copy in the repository's Actions secrets `ANDROID_KEYSTORE_BASE64`,
`ANDROID_KEYSTORE_PASSWORD`, `ANDROID_KEY_ALIAS` and `ANDROID_KEY_PASSWORD`. CI decodes it into
the runner's temporary directory, builds with `BT_SIGNING_STORE_FILE`,
`BT_SIGNING_STORE_PASSWORD`, `BT_SIGNING_KEY_ALIAS`, `BT_SIGNING_KEY_PASSWORD` and
`BT_VERSION_CODE` (the run number, so every build installs over the previous one), checks the
signature and deletes the key. On a tag `vX.Y.Z` it also passes `BT_VERSION_NAME=X.Y.Z` and a
second job publishes the APK as a GitHub Release, with its SHA-256 in the notes. Without those variables `assembleRelease` is unsigned. Losing
the key means the installed app can no longer be updated: it has to be uninstalled, with its
local data, and installed again.

## 12. Known gaps

- **Docker**: the compose stack, with the proxy profile on `localhost` (Caddy's own
  certificate), was run on the development machine on 2026-12-27: start-up from
  `.env.example`, the admin commands, client addresses through a proxy, the memory limit. A
  public host name with a real certificate has not been tried by the author of this code.
- **AI with a real model**: the Anthropic and OpenAI-compatible providers are tested
  against fake upstream servers and, end to end, against a local stand-in. No request
  has been sent to a real provider.
- **Signed release APK**: built and signature-checked locally; the minified code was
  exercised through the `staging` variant. Not yet installed on a phone.
- **App lock and night colours** are tested in unit tests (lock timing, stored choices,
  palette rendered on a bitmap); the system's biometric dialog has not been shown on a phone.
- **Update check and releases**: the check is tested against a local fake of the GitHub
  API; the release job has not run yet (no tag has been pushed).
- **Several babies** work as decided in D8, but the widget, tile, notifications and the
  sleep and bottle reminders follow the baby shown on that phone, one at a time; twins get
  no combined widget. Medicine reminders ring for the baby they were set for, and with
  more than one baby their notification and Settings row name that baby. Tested in unit
  and Robolectric tests only.
- **Overlapping sleep from two phones** is flagged and merged when a parent asks (SYNC.md §7), never automatically.
- **Paediatrician report**: its content is tested and its layout was drawn on bitmaps
  under Robolectric (which has no `PdfDocument`); the PDF file itself has not been
  produced on a phone yet.
- **Widget, tile, shortcuts and notifications** are tested under Robolectric (state,
  alarms, notification contents, widget text) and the widget was rendered there; none has
  been tried on a phone or launcher yet.
- **Instrumented UI tests**: none on a device. Compose UI tests run on the JVM under
  Robolectric (`src/test/.../ui/compose`, `createComposeRule`): logging a bottle or diaper in
  two taps with ≥ 56 dp targets, a label on everything tappable on Today, the baby switcher,
  the opt-in update check and the import report, in English and Spanish. Screens were also
  checked by hand on an emulator (API 34), in English and Spanish, light and dark.

## 13. Out of scope for v1 (model allows adding later)

Imperial units, photo attachments, roles/permissions inside a family.
(Breastfeeding, medicines, temperature, foods, milestones and vaccines were added as
event types in December 2026: DATABASE.md, migration 00003.)

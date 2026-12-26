# Statistics and prediction

> **Status: APPROVED 2026-10-08.** Implemented in both engines.
> The exact output shape is the Go type `stats.Output` (`server/internal/stats/types.go`),
> mirrored by `StatsOutput` in `android/stats`.

## 1. Rules

1. Statistics are **pure functions**: `f(events, reporting zone, range, now) → result`.
   No database access, no system clock, no randomness inside the engine.
2. No LLM is involved in any number.
3. Every metric reports its **`sample_size`**. Below the metric's minimum the value
   is `null` and the UI says "not enough data" instead of showing a fragile number.
4. The Go engine (`server/internal/stats`, `predict`) and the Kotlin engine
   (`android/stats`) implement this document. **`testdata/stats/*.json`** at the
   repository root holds fixtures — input events plus expected output — and both
   test suites must pass all of them. A change to a definition is a change to this
   document, the fixtures, and both engines in the same commit.
5. Language: results describe **association**, never cause.

## 2. Numeric conventions (needed for cross-language equality)

- Durations are integer **seconds**; volumes integer **ml**. Every result is an integer.
  Per-day rates that need one decimal are reported in tenths (`*_x10`: 55 means 5.5).
- **Mean**: `(2·sum + n) / (2·n)` in integer arithmetic, i.e. rounded half up.
- **Percentile p** of sorted values `x[0..n-1]`: linear interpolation at rank
  `(n − 1)·p/100` ("type 7", as in NumPy/R/Excel `PERCENTILE.INC`), computed with
  integers and rounded half up. Median = p50.
- **Spearman's ρ** is the one floating-point computation: average ranks for ties, then
  Pearson on the ranks with the same operations in the same order in both engines,
  reported as `ρ × 1000` rounded half away from zero.
- Events are processed in order of start time, then ID. The order of the input does not
  matter (tested).
- Deleted events are not part of the input. Open sleep sessions count up to `now` in
  per-day totals and are excluded from every duration distribution.

## 3. Days

- A **day** is `[00:00, next 00:00)` in the reporting zone, computed with zone
  rules (23 h / 25 h on DST days).
- A range of *N days* ending on day *D* is the N calendar days up to and including *D*.
  When *D* is today it is partial; **averages per day exclude the current partial day**.
- Point events belong to the day containing `started_at`.
- Interval events (sleep) contribute to each day the part of the interval that
  falls inside it.
- **Time-of-day of feeds** uses each event's own `timezone` (falling back to the
  reporting zone if it is unknown), so travel does not smear the pattern.
  **Time-of-day of naps** uses the reporting zone, because overlapping sessions recorded
  by two phones are merged before analysis.

### Weeks and months (`summary`)

`summary.weeks` and `summary.months` cut the range into calendar weeks (**Monday** to
Sunday, whatever the locale's first day of the week, so both engines agree) and calendar
months of the reporting zone, oldest first. A period is cut at the range's ends: its
`start` and `end` are its first and last day *inside* the range. `complete_days` counts
its complete days. Each period carries the range's per-day means, with the same
definitions and the same minimum of 3 days, over its complete days only:
`feeds_per_day_x10`, `avg_daily_ml` (days with a bottle), `avg_daily_breast_s` (days with
a breastfeed), `avg_sleep_s` (days with sleep, as `sleep.avg_total_s`) and
`diapers_per_day_x10` (days with a diaper). Day boundaries follow the zone's calendar, so a
period containing a DST change has one day of 23 or 25 hours.

## 4. Feeding

A **feed** is a bottle (with `amount_ml`) or a **breastfeeding session**. Breastfeeding
records are grouped into sessions in start order: a record joins the session of the records
before it when it starts at most **15 minutes** after the latest of them ended (or started,
while it is still open); otherwise it starts a new session. Switching sides is therefore one
feed. A session belongs to the day, and the hour, of its first record. Its *time at the
breast* is the sum of its records' `ended_at − started_at`; a record still open adds nothing
yet, and a session with an open record is *not ended*.

| Metric | Definition | Min n |
|---|---|---|
| Total today / per day | Σ `amount_ml` of bottles in the day | — |
| Total over range | Σ per-day totals | — |
| Average daily intake | mean of per-day totals over complete days with ≥ 1 bottle | 3 days |
| Feeds per day | count of feeds (bottles + sessions) per day; mean over complete days with ≥ 1 feed | 3 days |
| Average / median amount per bottle | over all bottles in range | 5 |
| Interval between feeds | `start[i+1] − start[i]` for consecutive feeds of either kind; median, p25, p75 | 5 |
| Daily trend | series of per-day totals, feeds, bottles, sessions and time at the breast | — |
| Distribution by time of day | 24 hourly buckets (event-local hour): feed count and ml | 5 |
| Bottles, sessions | counts over the range | — |
| Time at the breast | Σ over the range (`breast_s`) | — |
| Average daily time at the breast | mean of per-day time over complete days with ≥ 1 session | 3 days |
| Length of a session | distribution over ended sessions (`breastfeed_s`) | 5 |

Millilitres come from bottles only; nothing estimates the milk taken at the breast.

## 5. Diapers

Per day and over the range: `total`, `wet`, `dirty`, `both` — the kinds as recorded,
each diaper counted once. Mean per day over complete days with at least one diaper
(min 3 days). Daily trend = per-day series.

## 6. Sleep

**Normalization first.** Sessions of a baby are sorted by start; overlapping
sessions are merged into their union (kind = `night` if any part is night). All
metrics below use normalized sessions.

| Metric | Definition | Min n |
|---|---|---|
| Total sleep per day | Σ of session time clipped to the day | — |
| Night / day sleep per day | same, split by `sleep_kind` | — |
| Naps per day | naps whose **start** is in the day; mean over complete days | 3 days |
| Nap duration | mean, median, p25, p75, max over closed naps in range | 5 |
| Average nap start time | arithmetic mean of the start time (minutes after local midnight), per nap ordinal within its day (1st … 5th). Naps are daytime sleep, so no wrap-around at midnight is needed | 5 |

Two consecutive night sessions belong to the **same night** if the gap between
them is < 4 h.

## 7. Wake windows

A **wake window** is the gap between the end of one normalized session and the
start of the next, classified by its neighbours:

| Before → after | Class |
|---|---|
| night → night, gap < 4 h | night waking (not a wake window) |
| night → nap (or night → night with gap ≥ 4 h) | wake window, **ordinal 1** ("morning") |
| nap → nap | wake window, ordinal = naps since morning wake + 1 |
| nap → night | wake window, ordinal as above, flagged `before_bedtime` |

Gaps longer than 16 h are discarded as missing data, and reset the ordinal to
*unknown* (0) until the next night is seen; windows of unknown ordinal count in the
overall figures only. A window belongs to the range if it **ends** (the baby falls
asleep) inside it. Reported: median, p25, p75, min, max, mean, `sample_size` —
overall, per ordinal, and as a histogram with 15-minute bins. Min n = 5 per group.

## 8. Patterns

Shown only when the sample is adequate, always with *n*, always phrased as
association.

| Pattern | Method | Min n |
|---|---|---|
| Wake window ↔ following nap duration | Spearman rank correlation ρ over (window, next nap) pairs, plus median nap duration per wake-window tercile | 12 pairs |
| Nap duration by start time | median duration of naps grouped in 30-min start buckets (event-local) | 4 per bucket |
| Change over time | last 7 days of the range vs. the 7 before (only for ranges of 14 days or more): median wake window, median nap duration (min 5 each per period), mean daily intake (days with a bottle), mean daily sleep (min 3 complete days per period). Both values are reported; the UI shows them side by side | see left |

ρ is labelled: |ρ| < 0.2 none · 0.2–0.4 weak · 0.4–0.6 moderate · ≥ 0.6 strong.
The UI text for these labels says "associated with" and includes a fixed note that
this does not show cause.

### Trends over the range (`patterns.trends`)

Only for ranges of 14 days or more. Each metric is one value per **complete** day of the
range, taken only on days where it exists:

| Metric | Value of a day | Days used |
|---|---|---|
| `daily_sleep_s` | total sleep (§6) | days with any sleep |
| `night_sleep_s` | night sleep | days with any sleep |
| `day_sleep_s` | daytime sleep | days with any sleep |
| `naps_per_day` | naps (§6) | days with any sleep |
| `wake_window_median_s` | median of the wake windows ending in the day (§7) | days with ≥ 1 window |
| `daily_intake_ml` | Σ ml (§4) | days with ≥ 1 bottle |
| `feeds_per_day` | feeds (bottles and sessions) | days with ≥ 1 feed |
| `ml_per_feed` | Σ ml / bottles, rounded half up | days with ≥ 1 bottle |

`half_days` = ⌊complete days / 2⌋. The *first half* is the first `half_days` complete days
of the range, the *second half* the last `half_days` (the middle day of an odd count is in
neither). Per metric:

- `first`, `second` — median of the values in each half; `null` unless both halves have
  at least 5 values (`sample_first`, `sample_second`).
- `spearman_x1000` — ρ between the day's position in the range and its value, over every
  day with a value (`sample_size`); `null` below 10 days or when either is constant.
- `direction` — `up` or `down` (the sign of ρ) when |ρ|·√(n − 1) ≥ 2.5, computed in
  integers as `ρ×1000² · (n − 1) ≥ 6 250 000`; otherwise `none`. That is roughly
  |ρ| ≥ 0.69 over 14 days and ≥ 0.46 over 30: eight measures are tested at once, so the bar
  is set high enough that a pattern of chance rarely shows as a change.

A trend says that a measure moved with time in the records, not why. The UI shows the two
medians side by side, says "rising", "falling" or "no clear change", and repeats that
with many measures one may still look like a change by chance and that this is not a
medical assessment. No dates go into the result (the AI receives it): the app derives the
halves' dates from `range`.

## 9. Next-sleep prediction (v1)

Implemented by `server/internal/predict` and `android/stats/NextSleep.kt`; fixtures in
`testdata/predict`. Input: sleep events of the last 30 days (plus two), `now`, zone.
All times are truncated to whole seconds and output in UTC.

1. **As of now.** Events that start after `now` are ignored; a session that ends after
   `now` is still in progress. Sessions are normalized as in §6.
2. **Outcomes without an estimate** (`status`):
   - `asleep` — the last session is open;
   - `night_waking` — the last session is night sleep that ended between 20:00 and 05:00
     local time. Daytime wake windows say nothing about how long a night waking lasts;
   - `insufficient_data` — no sessions, awake for more than 16 h (stale records), or
     fewer than 3 comparable windows.
3. `T` = end of the last session; `k` = ordinal of the wake window now in progress
   (§7), obtained by treating `now` as the start of a nap.
4. **Sample** — completed wake windows that ended in the last 30 days:
   `same_ordinal` (ordinal `k`, if at least 5) → else `time_of_day` (window start within
   ± 90 min of `T`'s time of day, at least 5) → else `all` (at least 3).
5. **Recency weights** by whole days since the window ended: 0–3 → 4 · 4–7 → 3 ·
   8–14 → 2 · older → 1.
6. **Band** — weighted percentiles (smallest value whose cumulative weight reaches p % of
   the total; integers only): window = `[T + wP25, T + wP75]`, point = `T + wP50`. A band
   narrower than 20 minutes is replaced by 20 minutes centred on it.
7. **Kind** — `night` if the point's local time is before 06:00, or not earlier than
   45 minutes before the usual bedtime (lower median of the first session of each night
   in the last 14 days; with fewer than 3 bedtimes: from 19:00). Otherwise `nap`.
8. **Confidence** from the sample count *n* and the spread `(wP75 − wP25) / wP50`:

   | Confidence | Condition |
   |---|---|
   | high | n ≥ 10, spread ≤ 25 %, rule `same_ordinal` |
   | moderate | n ≥ 5, spread ≤ 45 % |
   | low | otherwise |

9. `overdue` is true when `now` is past the end of the window.

```json
{ "status": "ok", "kind": "nap",
  "window_start": "2026-10-08T06:20:00Z", "window_end": "2026-10-08T06:40:00Z",
  "point": "2026-10-08T06:30:00Z", "confidence": "moderate", "overdue": false,
  "basis": { "wake_window_ordinal": 1, "sample_size": 6, "sample_rule": "same_ordinal",
             "awake_since": "2026-10-08T05:00:00Z",
             "p25_s": 5100, "p50_s": 5400, "p75_s": 5700, "lookback_days": 30 } }
```

That example is worked out by hand in `predict.TestMorningEstimateByHand`. `basis` is
what the app shows under the estimate; the AI receives it without `awake_since`, and never
the times of the window (AI.md §4). The method is
intentionally simple and inspectable: it describes what usually happened, and the app
says so ("an estimate from past records, not a schedule").

**Known limits.** It knows nothing about illness, travel, a skipped nap or a short
night; the ordinal resets only at night sleep, so a day with an extra nap shifts the
later ordinals. The backtest below measures how it has done.

### Backtest (`predict.Backtest`, `NextSleepBacktest.run`)

Replays the estimate over recorded history, using at each step only what was known then.
Input: zone, `now`, a period of `days` (1–366) and sleep events reaching back `days` + 32
days. Fixtures in `testdata/backtest`.

1. Sessions are normalized as known at `now` (§9.1). Every pair of consecutive sessions
   (A, B) where A is closed and B **starts** in the period — from 00:00 of the day
   `days − 1` before `now`'s day in the zone, up to `now` — is one *replay*.
2. The estimate is computed with `now = end of A` over the same events (§9.1 hides
   everything that started later). If its status is not `ok`, the replay counts in
   `no_estimate` (night wakings, too little history, stale records).
3. Otherwise it is *evaluated*: a **hit** when `window_start ≤ start of B ≤ window_end`;
   its error is `|start of B − point|` in seconds.
4. Reported: `evaluated`, `no_estimate`, `hits`, `hit_rate_pct` = `(200·hits + n) / (2n)`
   (rounded half up) and `median_error_s`, both `null` below 10 evaluated replays; and
   per confidence level in the order `high`, `moderate`, `low`: `evaluated`, `hits`,
   `hit_rate_pct` (`null` below 5).

How to read it: the window is the middle half of past wake windows, so even if every day
repeated the past exactly, only about half of the actual starts would fall inside it.
The app says so next to the figure.

## 10. Growth

Not part of the statistics engine. Measurements are stored as events and the growth card
reads them directly.

**WHO percentiles** (app only, `domain/Growth.kt`). When the baby's sex is given in the
profile, the latest weight, length/height and head circumference are placed in the WHO
Child Growth Standards for that sex at the baby's age in days on the measurement's local
date (0–1856 days; outside, nothing is shown):

- Reference: WHO LMS parameters by day, shipped as `assets/who_growth_lms.csv`
  (converted unchanged by `tools/who-growth`; © WHO, non-commercial use with acknowledgement).
- `z = ((x/M)^L − 1) / (L·S)` (`ln(x/M)/S` when L = 0). Beyond ±3, WHO's restricted
  application: `z = ±3 + (x − SD±3) / (SD±3 − SD±2)`, so the skewed tail is not stretched.
  The test checks that every published SD line (−4 … +4) comes out at its whole z-score.
- Percentile = 100·Φ(z), shown rounded, as "below 1" / "above 99" at the ends.

**WHO curves** (`GrowthCurves`, the growth card's chart). With the sex given, each kind of
measurement is drawn over WHO's percentile lines 3, 15, 50, 85 and 97 (z = ∓1.881, ∓1.036,
0; the line's value is the LMS inverse `M·(1 + L·S·z)^(1/L)`, `M·e^(S·z)` when L = 0). The
chart runs from birth to a month after the latest measurement (at least 91 days, at most the
end of the tables), with the lines sampled about 60 times. Only measurements inside the
tables are drawn. Without the sex the card keeps the plain bar chart of weights.

This is floating point, unlike §2: it is a lookup in a published reference, not a
statistic of the family's records, and nothing else is derived from it. The wording is
neutral (where the measurement sits, what a percentile means, that the course over time
and the paediatrician's reading matter more, including for babies born early); it never
says normal, low or high. Percentiles are not sent to the AI.

## 11. Where it runs

| | |
|---|---|
| Server | `GET /api/v1/babies/{id}/stats?days=&end=&tz=` → `stats.Compute`; `GET …/predictions/next-sleep?tz=` → `predict.NextSleep`. Also the input of the AI context. |
| Android | `StatsViewModel` → `Stats.compute` and `NextSleepBacktest.run` (over the selected range; a card on Statistics), `TodayViewModel` → `NextSleep.estimate`, over the local database, so both work offline and include unsynced records. The estimate is refreshed every 30 s while Today is visible. Charts are plain Compose `Canvas` bars (no chart library). |
| Fixtures | `testdata/stats/*.json`, `testdata/predict/*.json` and `testdata/backtest/*.json`. Inputs come from `generate_inputs.py`; expected outputs are written by `UPDATE_FIXTURES=1 go test ./internal/stats/ ./internal/predict/` after the hand-checked Go tests pass. The Kotlin test fails on any difference. |

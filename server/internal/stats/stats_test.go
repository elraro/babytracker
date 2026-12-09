package stats

import (
	"bytes"
	"encoding/json"
	"fmt"
	"os"
	"path/filepath"
	"reflect"
	"testing"
	"time"
)

func TestPercentile(t *testing.T) {
	tests := []struct {
		sorted []int
		pct    int
		want   int
	}{
		{[]int{7}, 50, 7},
		{[]int{1, 2, 3, 4}, 50, 3}, // 2.5 rounds half up
		{[]int{1, 2, 3, 4}, 25, 2}, // 1.75
		{[]int{1, 2, 3, 4}, 75, 3}, // 3.25
		{[]int{10, 20, 30, 40, 50}, 25, 20},
		{[]int{10, 20, 30, 40, 50}, 75, 40},
		{[]int{0, 100}, 25, 25},
		{[]int{0, 1}, 50, 1}, // 0.5 rounds up
		{[]int{5400, 5460, 6120, 6900}, 50, 5790},
	}
	for _, tc := range tests {
		if got := percentile(tc.sorted, tc.pct); got != tc.want {
			t.Errorf("percentile(%v, %d) = %d, want %d", tc.sorted, tc.pct, got, tc.want)
		}
	}
}

func TestMeanHalfUp(t *testing.T) {
	for _, tc := range []struct {
		xs   []int
		want int
	}{{[]int{1, 2}, 2}, {[]int{1, 1, 2}, 1}, {[]int{120, 150, 180}, 150}, {[]int{0}, 0}, {[]int{1, 2, 2}, 2}} {
		if got := meanHalfUp(tc.xs); got != tc.want {
			t.Errorf("meanHalfUp(%v) = %d, want %d", tc.xs, got, tc.want)
		}
	}
}

func TestSpearman(t *testing.T) {
	tests := []struct {
		name   string
		xs, ys []int
		want   int
		ok     bool
	}{
		{"perfect", []int{1, 2, 3, 4, 5}, []int{10, 20, 30, 40, 50}, 1000, true},
		{"inverse", []int{1, 2, 3, 4, 5}, []int{9, 7, 5, 3, 1}, -1000, true},
		// Classic textbook example: d² = 0+1+1+1+1 → rho = 1 - 6·4/(5·24) = 0.8
		{"textbook", []int{1, 2, 3, 4, 5}, []int{1, 3, 2, 5, 4}, 800, true},
		// Ties take the average rank: ranks x = 1, 2.5, 2.5, 4.
		{"ties", []int{10, 20, 20, 30}, []int{1, 2, 3, 4}, 949, true},
		{"constant", []int{5, 5, 5}, []int{1, 2, 3}, 0, false},
	}
	for _, tc := range tests {
		got, ok := spearmanX1000(tc.xs, tc.ys)
		if got != tc.want || ok != tc.ok {
			t.Errorf("%s: spearman = %d, %v; want %d, %v", tc.name, got, ok, tc.want, tc.ok)
		}
	}
}

func at(s string) time.Time {
	t, err := time.Parse(time.RFC3339, s)
	if err != nil {
		panic(err)
	}
	return t
}

func sleepEvent(id, start, end, kind string) Event {
	e := Event{ID: id, Type: "sleep", StartedAt: at(start), SleepKind: &kind, Timezone: "Europe/Madrid"}
	if end != "" {
		t := at(end)
		e.EndedAt = &t
	}
	return e
}

func TestNormalizeMergesOverlaps(t *testing.T) {
	sessions := Normalize([]Event{
		sleepEvent("b", "2026-10-08T08:30:00Z", "2026-10-08T09:20:00Z", "nap"),
		sleepEvent("a", "2026-10-08T08:00:00Z", "2026-10-08T09:00:00Z", "nap"),
		sleepEvent("c", "2026-10-08T09:20:00Z", "2026-10-08T09:40:00Z", "nap"), // touches: separate
		sleepEvent("d", "2026-10-08T18:00:00Z", "", "night"),
		sleepEvent("e", "2026-10-08T18:10:00Z", "2026-10-08T18:40:00Z", "nap"), // inside an open session
		{ID: "x", Type: "bottle", StartedAt: at("2026-10-08T08:10:00Z")},
	})
	if len(sessions) != 3 {
		t.Fatalf("got %d sessions, want 3: %+v", len(sessions), sessions)
	}
	if !sessions[0].Start.Equal(at("2026-10-08T08:00:00Z")) || !sessions[0].End.Equal(at("2026-10-08T09:20:00Z")) || sessions[0].Night {
		t.Errorf("merged nap = %+v", sessions[0])
	}
	if sessions[2].End != nil || !sessions[2].Night {
		t.Errorf("open night session = %+v", sessions[2])
	}
}

func TestWakeWindowClassification(t *testing.T) {
	windows := WakeWindowsOf(Normalize([]Event{
		sleepEvent("n1", "2026-10-07T19:00:00Z", "2026-10-08T01:00:00Z", "night"),
		sleepEvent("n2", "2026-10-08T01:20:00Z", "2026-10-08T05:00:00Z", "night"), // 20 min: a night waking
		sleepEvent("a", "2026-10-08T06:30:00Z", "2026-10-08T07:30:00Z", "nap"),
		sleepEvent("b", "2026-10-08T09:30:00Z", "", "nap"), // unfinished
	}))
	if len(windows) != 2 {
		t.Fatalf("got %d windows, want 2: %+v", len(windows), windows)
	}
	if w := windows[0]; w.Duration != 5400 || w.Ordinal != 1 || w.NextNap != 3600 || w.BeforeBedtime {
		t.Errorf("morning window = %+v", w)
	}
	if w := windows[1]; w.Duration != 7200 || w.Ordinal != 2 || w.NextNap != -1 {
		t.Errorf("second window = %+v", w)
	}

	// Data starting with a nap: the position in the day is unknown until a night is seen;
	// a gap longer than 16 h is missing data, not a wake window.
	windows = WakeWindowsOf(Normalize([]Event{
		sleepEvent("a", "2026-10-08T08:00:00Z", "2026-10-08T09:00:00Z", "nap"),
		sleepEvent("b", "2026-10-08T11:00:00Z", "2026-10-08T12:00:00Z", "nap"),
		sleepEvent("n", "2026-10-08T19:00:00Z", "2026-10-09T05:00:00Z", "night"),
		sleepEvent("c", "2026-10-10T08:00:00Z", "2026-10-10T09:00:00Z", "nap"), // 27 h later
		sleepEvent("d", "2026-10-10T11:00:00Z", "2026-10-10T12:00:00Z", "nap"),
	}))
	var got []int
	for _, w := range windows {
		got = append(got, w.Ordinal)
	}
	if want := []int{0, 0, 0}; !reflect.DeepEqual(got, want) {
		t.Errorf("ordinals = %v, want %v (windows %+v)", got, want, windows)
	}
	if !windows[1].BeforeBedtime {
		t.Error("window before night sleep is not flagged")
	}
}

type fixture struct {
	Input    Input           `json:"input"`
	Expected json.RawMessage `json:"expected"`
}

func loadFixture(t *testing.T, name string) (fixture, string) {
	t.Helper()
	path := filepath.Join("..", "..", "..", "testdata", "stats", name+".json")
	raw, err := os.ReadFile(path)
	if err != nil {
		t.Fatal(err)
	}
	var f fixture
	if err := json.Unmarshal(raw, &f); err != nil {
		t.Fatalf("%s: %v", name, err)
	}
	return f, path
}

// TestBasicDayByHand checks one fixture against numbers worked out on paper, so that the
// golden files are not merely "whatever the code produced".
func TestBasicDayByHand(t *testing.T) {
	f, _ := loadFixture(t, "basic_day")
	out, err := Compute(f.Input)
	if err != nil {
		t.Fatal(err)
	}
	// 8 October in Madrid runs from 22:00Z on the 7th to 22:00Z on the 8th; "now" is 20:00Z.
	if out.Range.CompleteDays != 0 || out.Range.Start != "2026-10-08" {
		t.Errorf("range = %+v", out.Range)
	}
	if out.Feeding.TodayMl != 450 || out.Feeding.TodayFeeds != 3 {
		t.Errorf("feeding today = %d ml in %d feeds", out.Feeding.TodayMl, out.Feeding.TodayFeeds)
	}
	// Two intervals (3 h 30 and 4 h) are below the minimum sample of five.
	if out.Feeding.IntervalS.Median != nil || out.Feeding.IntervalS.SampleSize != 2 {
		t.Errorf("interval = %+v", out.Feeding.IntervalS)
	}
	// 07:30, 11:00 and 15:00 local.
	for hour, want := range map[int]int{7: 150, 11: 120, 15: 180, 12: 0} {
		if got := out.Feeding.ByHour[hour].TotalMl; got != want {
			t.Errorf("ml at %d h = %d, want %d", hour, got, want)
		}
	}
	if out.Diapers.Today != (DiaperCounts{Total: 2, Wet: 1, Both: 1}) {
		t.Errorf("diapers = %+v", out.Diapers.Today)
	}
	// Night: 00:00–07:10 local (25 800 s) plus the open session 21:20–22:00 "now" (2 400 s).
	// Day: naps of 50 min and 70 min.
	want := SleepDay{Date: "2026-10-08", TotalS: 35400, NightS: 28200, DayS: 7200, Naps: 2}
	if out.Sleep.Today != want {
		t.Errorf("sleep today = %+v, want %+v", out.Sleep.Today, want)
	}
	// Wake windows: 2 h 35 after the night, 2 h 55 between naps, 6 h 40 before bedtime.
	if out.WakeWindows.Overall.SampleSize != 3 || out.WakeWindows.Overall.Median != nil {
		t.Errorf("wake windows = %+v", out.WakeWindows.Overall)
	}
	var bins []int
	for _, b := range out.WakeWindows.Histogram {
		if b.Count > 0 {
			bins = append(bins, b.FromS)
		}
	}
	if !reflect.DeepEqual(bins, []int{9000, 9900, 23400}) {
		t.Errorf("histogram bins = %v", bins)
	}
}

// TestBreastfeedingByHand: 8 October in Madrid (UTC+2), "now" 20:00Z.
func TestBreastfeedingByHand(t *testing.T) {
	end := func(s string) *time.Time { v := at(s); return &v }
	ml := 90
	side := func(id, start string, stop *time.Time) Event {
		return Event{ID: id, Type: "breastfeed", StartedAt: at(start), EndedAt: stop, Timezone: "Europe/Madrid"}
	}
	in := Input{Timezone: "Europe/Madrid", End: "2026-10-08", Days: 1, Now: at("2026-10-08T20:00:00Z"), Events: []Event{
		side("a", "2026-10-08T05:00:00Z", end("2026-10-08T05:14:00Z")),
		// Six minutes later on the other side: the same feed.
		side("b", "2026-10-08T05:20:00Z", end("2026-10-08T05:28:00Z")),
		{ID: "c", Type: "bottle", StartedAt: at("2026-10-08T08:00:00Z"), Timezone: "Europe/Madrid", AmountMl: &ml},
		side("d", "2026-10-08T11:00:00Z", end("2026-10-08T11:10:00Z")),
		// Sixteen minutes after the previous one ended: a new feed.
		side("e", "2026-10-08T11:26:00Z", end("2026-10-08T11:30:00Z")),
		// Still going on: a feed, without a length yet.
		side("f", "2026-10-08T14:00:00Z", nil),
	}}
	out, err := Compute(in)
	if err != nil {
		t.Fatal(err)
	}
	f := out.Feeding
	if f.Feeds != 5 || f.Bottles != 1 || f.Breastfeeds != 4 || f.TodayFeeds != 5 {
		t.Errorf("feeds = %d, bottles = %d, breastfeeds = %d", f.Feeds, f.Bottles, f.Breastfeeds)
	}
	// 14 + 8 + 10 + 4 minutes; the open record has no length yet.
	if f.BreastS != 2160 || f.Daily[0].BreastS != 2160 {
		t.Errorf("breast_s = %d", f.BreastS)
	}
	// Ended sessions: 22, 10 and 4 minutes, below the minimum sample of five.
	if f.BreastfeedS.SampleSize != 3 || f.BreastfeedS.Median != nil {
		t.Errorf("breastfeed_s = %+v", f.BreastfeedS)
	}
	// Starts 07:00, 10:00, 13:00, 13:26, 16:00 local: four intervals.
	if f.IntervalS.SampleSize != 4 {
		t.Errorf("intervals = %+v", f.IntervalS)
	}
	// ml only from the bottle; the hour of the first session counts a feed without ml.
	if f.TotalMl != 90 || f.ByHour[7].Feeds != 1 || f.ByHour[7].TotalMl != 0 || f.ByHour[10].TotalMl != 90 {
		t.Errorf("ml = %d, 07 h = %+v, 10 h = %+v", f.TotalMl, f.ByHour[7], f.ByHour[10])
	}
}

// TestTrendsByHand: 16 days, the last still in progress. One bottle a day at 09:00 local,
// 100 ml on the first day and 10 ml more each day; nothing else.
func TestTrendsByHand(t *testing.T) {
	loc, _ := time.LoadLocation("Europe/Madrid")
	in := Input{Timezone: "Europe/Madrid", End: "2026-10-16", Days: 16, Now: time.Date(2026, 10, 16, 12, 0, 0, 0, loc)}
	for d := 0; d < 16; d++ {
		if d == 7 {
			continue // 8 October: no feeds (it is in neither half, and must not divide by zero)
		}
		ml := 100 + 10*d
		in.Events = append(in.Events, Event{
			ID: "b" + string(rune('a'+d)), Type: "bottle", Timezone: "Europe/Madrid",
			StartedAt: time.Date(2026, 10, 1+d, 9, 0, 0, 0, loc).UTC(), AmountMl: &ml,
		})
	}
	out, err := Compute(in)
	if err != nil {
		t.Fatal(err)
	}
	tr := out.Patterns.Trends
	// 15 complete days: halves of 7 (1–7 October and 9–15 October), the 8th in neither.
	if tr.HalfDays != 7 || len(tr.Metrics) != 8 {
		t.Fatalf("trends = %+v", tr)
	}
	byName := map[string]Trend{}
	for _, m := range tr.Metrics {
		byName[m.Metric] = m
	}
	intake := byName["daily_intake_ml"]
	// Medians: 4 October (130 ml) and 12 October (210 ml); strictly rising, so ρ = 1.
	if *intake.First != 130 || *intake.Second != 210 || *intake.SpearmanX1000 != 1000 ||
		intake.Direction != "up" || intake.SampleSize != 14 || intake.SampleFirst != 7 {
		t.Errorf("daily intake = %+v", intake)
	}
	if perFeed := byName["ml_per_feed"]; *perFeed.Second != 210 || perFeed.Direction != "up" {
		t.Errorf("ml per feed = %+v", perFeed)
	}
	// One feed every day: constant, so no correlation and no direction.
	if feeds := byName["feeds_per_day"]; feeds.SpearmanX1000 != nil || feeds.Direction != "none" || *feeds.First != 1 {
		t.Errorf("feeds per day = %+v", feeds)
	}
	// No sleep recorded: no days, nothing to report.
	if sleep := byName["daily_sleep_s"]; sleep.SampleSize != 0 || sleep.First != nil || sleep.SpearmanX1000 != nil {
		t.Errorf("daily sleep = %+v", sleep)
	}

	// Too short a range: no trends.
	in.Days = 13
	out, _ = Compute(in)
	if out.Patterns.Trends.HalfDays != 0 || len(out.Patterns.Trends.Metrics) != 0 {
		t.Errorf("13-day trends = %+v", out.Patterns.Trends)
	}
}

func TestTrendThreshold(t *testing.T) {
	// |ρ|·√(n−1) ≥ 2.5: over 14 days ρ = 0.694 passes, 0.693 does not.
	for _, tc := range []struct {
		rho, n int
		want   bool
	}{{694, 14, true}, {693, 14, false}, {465, 30, true}, {464, 30, false}} {
		if got := tc.rho*tc.rho*(tc.n-1) >= trendThreshold; got != tc.want {
			t.Errorf("ρ=%d n=%d: %v", tc.rho, tc.n, got)
		}
	}
}

func TestDaylightSavingDays(t *testing.T) {
	f, _ := loadFixture(t, "dst_autumn")
	out, err := Compute(f.Input)
	if err != nil {
		t.Fatal(err)
	}
	// 24, 25 (25 hours) and 26 October.
	feeds := []int{out.Feeding.Daily[0].Feeds, out.Feeding.Daily[1].Feeds, out.Feeding.Daily[2].Feeds}
	if !reflect.DeepEqual(feeds, []int{0, 3, 1}) {
		t.Errorf("feeds per day = %v", feeds)
	}
	// The repeated hour: 02:30 happens twice and both feeds land in hour 2.
	if out.Feeding.ByHour[2].Feeds != 2 {
		t.Errorf("feeds at 02 h = %d, want 2", out.Feeding.ByHour[2].Feeds)
	}
	// Night sleep on the 25th: 00:00–06:30 local is 7 h 30 of real time (the hour repeats),
	// plus 20:00–24:00 = 4 h. Nap 75 min.
	if d := out.Sleep.Daily[1]; d.NightS != (7*3600+1800)+4*3600 || d.DayS != 4500 {
		t.Errorf("sleep on the 25-hour day = %+v", d)
	}
	if out.Diapers.Daily[1].Dirty != 1 || out.Diapers.Daily[2].Total != 0 {
		t.Errorf("diaper at 23:59:59 = %+v / %+v", out.Diapers.Daily[1], out.Diapers.Daily[2])
	}

	f, _ = loadFixture(t, "dst_spring")
	if out, err = Compute(f.Input); err != nil {
		t.Fatal(err)
	}
	// 29 March has 23 hours: 00:00 and 23:59 belong to it, the next 00:00 does not.
	if d := out.Feeding.Daily[1]; d.Feeds != 2 || d.TotalMl != 185 {
		t.Errorf("feeds on the 23-hour day = %+v", d)
	}
	// Night sleep on the 29th: 00:00–07:00 local is only 6 h of real time.
	if d := out.Sleep.Daily[1]; d.NightS != 6*3600 {
		t.Errorf("night sleep on the 23-hour day = %d s", d.NightS)
	}
}

func TestInvalidInput(t *testing.T) {
	now := at("2026-10-08T12:00:00Z")
	for name, in := range map[string]Input{
		"timezone": {Timezone: "Mars/Olympus", End: "2026-10-08", Days: 7, Now: now},
		"local":    {Timezone: "Local", End: "2026-10-08", Days: 7, Now: now},
		"date":     {Timezone: "Europe/Madrid", End: "8/10/2026", Days: 7, Now: now},
		"days":     {Timezone: "Europe/Madrid", End: "2026-10-08", Days: 0, Now: now},
	} {
		if _, err := Compute(in); err == nil {
			t.Errorf("%s: expected an error", name)
		}
	}
}

// TestFixtures compares the engine with every golden file shared with the Kotlin engine.
// Run with UPDATE_FIXTURES=1 to rewrite the expected outputs after a deliberate change
// to a definition; review the diff, and update docs/STATISTICS.md in the same commit.
func TestFixtures(t *testing.T) {
	paths, err := filepath.Glob(filepath.Join("..", "..", "..", "testdata", "stats", "*.json"))
	if err != nil || len(paths) == 0 {
		t.Fatalf("no fixtures found: %v", err)
	}
	for _, path := range paths {
		name := filepath.Base(path[:len(path)-len(".json")])
		t.Run(name, func(t *testing.T) {
			f, _ := loadFixture(t, name)
			out, err := Compute(f.Input)
			if err != nil {
				t.Fatal(err)
			}
			got, err := json.Marshal(out)
			if err != nil {
				t.Fatal(err)
			}
			if os.Getenv("UPDATE_FIXTURES") == "1" {
				f.Expected = got
				raw, err := json.MarshalIndent(f, "", " ")
				if err != nil {
					t.Fatal(err)
				}
				if err := os.WriteFile(path, append(raw, '\n'), 0o644); err != nil {
					t.Fatal(err)
				}
				return
			}
			var want, have any
			if err := json.Unmarshal(f.Expected, &want); err != nil || want == nil {
				t.Fatalf("fixture has no expected output (run with UPDATE_FIXTURES=1): %v", err)
			}
			_ = json.Unmarshal(got, &have)
			if !reflect.DeepEqual(want, have) {
				var pretty bytes.Buffer
				_ = json.Indent(&pretty, got, "", " ")
				t.Errorf("output differs from %s; got:\n%s", path, pretty.String())
			}
		})
	}
}

// TestDeterministic guards against map iteration order or other hidden state leaking in.
func TestDeterministic(t *testing.T) {
	f, _ := loadFixture(t, "month_30d")
	first, _ := Compute(f.Input)
	a, _ := json.Marshal(first)
	for i := 0; i < 20; i++ {
		// The order of the input must not matter either.
		events := f.Input.Events
		for l, r := 0, len(events)-1; l < r; l, r = l+1, r-1 {
			events[l], events[r] = events[r], events[l]
		}
		out, _ := Compute(f.Input)
		b, _ := json.Marshal(out)
		if !bytes.Equal(a, b) {
			t.Fatalf("run %d produced a different result", i)
		}
	}
}

func TestSummaryByHand(t *testing.T) {
	madrid, err := time.LoadLocation("Europe/Madrid")
	if err != nil {
		t.Fatal(err)
	}
	local := func(day, hour, minute int) time.Time {
		return time.Date(2026, time.March, day, hour, minute, 0, 0, madrid)
	}
	ml := 100
	var events []Event
	// A bottle at 08:00 every day from Tuesday 24 March to Thursday 2 April (day 33 = 2 April).
	for day := 24; day <= 33; day++ {
		events = append(events, Event{ID: fmt.Sprintf("b%02d", day), Type: "bottle", StartedAt: local(day, 8, 0), Timezone: "Europe/Madrid", AmountMl: &ml})
	}
	// Late on Sunday 29 March, the 23-hour day when clocks go forward: still that Sunday.
	events = append(events, Event{ID: "late", Type: "bottle", StartedAt: local(29, 23, 30), Timezone: "Europe/Madrid", AmountMl: &ml})
	wet := "wet"
	for day := 24; day <= 26; day++ {
		for _, hour := range []int{9, 15} {
			events = append(events, Event{ID: fmt.Sprintf("d%02d%02d", day, hour), Type: "diaper", StartedAt: local(day, hour, 0), Timezone: "Europe/Madrid", DiaperKind: &wet})
		}
	}
	out, err := Compute(Input{Timezone: "Europe/Madrid", End: "2026-04-02", Days: 10, Now: local(33, 12, 0), Events: events})
	if err != nil {
		t.Fatal(err)
	}
	value := func(v Value) string { return v.String() }
	type want struct {
		start, end         string
		complete           int
		ml, feeds, diapers string
	}
	check := func(name string, got []Period, expected []want) {
		t.Helper()
		if len(got) != len(expected) {
			t.Fatalf("%s: %d periods, want %d: %+v", name, len(got), len(expected), got)
		}
		for i, w := range expected {
			p := got[i]
			if p.Start != w.start || p.End != w.end || p.CompleteDays != w.complete ||
				value(p.AvgDailyMl) != w.ml || value(p.FeedsPerDayX10) != w.feeds || value(p.DiapersPerDayX10) != w.diapers {
				t.Errorf("%s[%d] = %s–%s complete %d ml %s feeds %s diapers %s, want %+v", name, i, p.Start, p.End,
					p.CompleteDays, value(p.AvgDailyMl), value(p.FeedsPerDayX10), value(p.DiapersPerDayX10), w)
			}
			if p.AvgSleepS.Value != nil || p.AvgDailyBreastS.Value != nil {
				t.Errorf("%s[%d]: sleep or breast without records", name, i)
			}
		}
	}
	// Weeks start on Monday 23 and Monday 30 March and are cut at the range's ends. Thursday
	// 2 April is in progress: counted in neither mean.
	check("weeks", out.Summary.Weeks, []want{
		// 700 ml over 6 days → 116.7, rounded half up; 7 feeds → 1.2 a day; diapers on 3 days.
		{"2026-03-24", "2026-03-29", 6, "117 (n=6)", "12 (n=6)", "20 (n=3)"},
		{"2026-03-30", "2026-04-02", 3, "100 (n=3)", "10 (n=3)", "nil (n=0)"},
	})
	check("months", out.Summary.Months, []want{
		{"2026-03-24", "2026-03-31", 8, "113 (n=8)", "11 (n=8)", "20 (n=3)"},
		{"2026-04-01", "2026-04-02", 1, "nil (n=1)", "nil (n=1)", "nil (n=0)"},
	})
}

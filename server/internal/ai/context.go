package ai

import (
	"time"

	"babytracker/internal/predict"
	"babytracker/internal/stats"
)

const (
	KindOverview = "overview"
	KindSleep    = "sleep"
	KindFeeding  = "feeding"
)

// ValidKind reports whether kind is one of the fixed analyses.
func ValidKind(kind string) bool {
	return kind == KindOverview || kind == KindSleep || kind == KindFeeding
}

// Context is everything a provider is told about a family: summaries produced by the
// statistics engine. By construction it has no place for a name, a date of birth, a note, an
// identifier or an individual event, nor for a date, a clock time or a time zone: days are
// counted back from today, and the estimate is sent without its times, which would give away
// when the baby last woke up (docs/AI.md §4).
type Context struct {
	AnalysisKind string     `json:"analysis_kind"`
	Subject      Subject    `json:"subject"`
	Range        Range      `json:"range"`
	Observed     Observed   `json:"observed"`
	Calculated   Calculated `json:"calculated"`
	// Prediction is nil for analyses that are not about sleep.
	Prediction *Prediction `json:"prediction"`
}

// Subject has the age in whole weeks: a provider knows the day it is asked, so an age in days
// would be the date of birth.
type Subject struct {
	AgeWeeks int `json:"age_weeks"`
}

type Range struct {
	Days int `json:"days"`
	// CompleteDays excludes today while it is still in progress.
	CompleteDays int `json:"complete_days"`
}

type Observed struct {
	Feeding *ObservedFeeding    `json:"feeding,omitempty"`
	Diapers *stats.DiaperCounts `json:"diapers,omitempty"`
	Sleep   *ObservedSleep      `json:"sleep,omitempty"`
}

type ObservedFeeding struct {
	Feeds   int `json:"feeds"`
	TotalMl int `json:"total_ml"`
}

type ObservedSleep struct {
	Naps        int `json:"naps"`
	WakeWindows int `json:"wake_windows"`
}

type Calculated struct {
	Feeding     *Feeding           `json:"feeding,omitempty"`
	Diapers     *Diapers           `json:"diapers,omitempty"`
	Sleep       *Sleep             `json:"sleep,omitempty"`
	WakeWindows *stats.WakeWindows `json:"wake_windows,omitempty"`
	Patterns    *stats.Patterns    `json:"patterns,omitempty"`
}

// The types below are those of the statistics engine with "days_ago" instead of "date". An
// outer field hides the embedded one of the same JSON name, and an absent one is left out.
type noDate = *struct{}

type Feeding struct {
	stats.Feeding
	Daily []FeedingDay `json:"daily"`
}

type FeedingDay struct {
	DaysAgo int `json:"days_ago"`
	stats.FeedingDay
	Date noDate `json:"date,omitempty"`
}

type Diapers struct {
	stats.Diapers
	Daily []DiaperDay `json:"daily"`
}

type DiaperDay struct {
	DaysAgo int `json:"days_ago"`
	stats.DiaperCounts
}

type Sleep struct {
	stats.Sleep
	Today SleepDay   `json:"today"`
	Daily []SleepDay `json:"daily"`
}

type SleepDay struct {
	DaysAgo int `json:"days_ago"`
	stats.SleepDay
	Date noDate `json:"date,omitempty"`
}

// Prediction is the next-sleep estimate without any instant; the app shows the times itself.
type Prediction struct {
	Status     string           `json:"status"`
	Kind       *string          `json:"kind"`
	Confidence *string          `json:"confidence"`
	Overdue    *bool            `json:"overdue"`
	Basis      *PredictionBasis `json:"basis"`
}

type PredictionBasis struct {
	WakeWindowOrdinal int    `json:"wake_window_ordinal"`
	SampleSize        int    `json:"sample_size"`
	SampleRule        string `json:"sample_rule"`
	P25S              int    `json:"p25_s"`
	P50S              int    `json:"p50_s"`
	P75S              int    `json:"p75_s"`
	LookbackDays      int    `json:"lookback_days"`
}

// BuildContext selects from the engines' output what an analysis of the given kind needs.
// dateOfBirth is used only to derive the age in weeks as of now in loc.
func BuildContext(kind string, dateOfBirth, now time.Time, loc *time.Location, s stats.Output, next predict.Output) Context {
	today := now.In(loc).Format(time.DateOnly)
	c := Context{
		AnalysisKind: kind,
		Subject:      Subject{AgeWeeks: max(0, daysBetween(dateOfBirth.Format(time.DateOnly), today)/7)},
		Range:        Range{Days: s.Range.Days, CompleteDays: s.Range.CompleteDays},
	}

	if kind == KindOverview || kind == KindFeeding {
		feeding := Feeding{Feeding: s.Feeding, Daily: make([]FeedingDay, 0, len(s.Feeding.Daily))}
		for _, d := range s.Feeding.Daily {
			feeding.Daily = append(feeding.Daily, FeedingDay{DaysAgo: daysBetween(d.Date, today), FeedingDay: d})
		}
		// Hours without feeds carry no information; leaving them out keeps the context small.
		feeding.ByHour = nil
		for _, h := range s.Feeding.ByHour {
			if h.Feeds > 0 {
				feeding.ByHour = append(feeding.ByHour, h)
			}
		}
		c.Observed.Feeding = &ObservedFeeding{Feeds: s.Feeding.Feeds, TotalMl: s.Feeding.TotalMl}
		c.Calculated.Feeding = &feeding
	}
	if kind == KindOverview {
		diapers := Diapers{Diapers: s.Diapers, Daily: make([]DiaperDay, 0, len(s.Diapers.Daily))}
		for _, d := range s.Diapers.Daily {
			diapers.Daily = append(diapers.Daily, DiaperDay{DaysAgo: daysBetween(d.Date, today), DiaperCounts: d.DiaperCounts})
		}
		c.Observed.Diapers = &diapers.Total
		c.Calculated.Diapers = &diapers
	}
	if kind == KindOverview || kind == KindSleep {
		windows, patterns := s.WakeWindows, s.Patterns
		sleep := Sleep{
			Sleep: s.Sleep,
			Today: SleepDay{SleepDay: s.Sleep.Today},
			Daily: make([]SleepDay, 0, len(s.Sleep.Daily)),
		}
		naps := 0
		for _, d := range s.Sleep.Daily {
			naps += d.Naps
			sleep.Daily = append(sleep.Daily, SleepDay{DaysAgo: daysBetween(d.Date, today), SleepDay: d})
		}
		// The histogram is a chart, not something to put into words.
		windows.Histogram = nil
		c.Observed.Sleep = &ObservedSleep{Naps: naps, WakeWindows: windows.Overall.SampleSize}
		c.Calculated.Sleep, c.Calculated.WakeWindows, c.Calculated.Patterns = &sleep, &windows, &patterns
		c.Prediction = predictionFrom(next)
	}
	return c
}

func predictionFrom(p predict.Output) *Prediction {
	out := &Prediction{Status: p.Status, Kind: p.Kind, Confidence: p.Confidence, Overdue: p.Overdue}
	if b := p.Basis; b != nil {
		out.Basis = &PredictionBasis{
			WakeWindowOrdinal: b.WakeWindowOrdinal, SampleSize: b.SampleSize, SampleRule: b.SampleRule,
			P25S: b.P25S, P50S: b.P50S, P75S: b.P75S, LookbackDays: b.LookbackDays,
		}
	}
	return out
}

// daysBetween counts calendar days between two dates (YYYY-MM-DD). The dates come from the
// statistics engine and the database, so they are well formed.
func daysBetween(from, to string) int {
	a, _ := time.Parse(time.DateOnly, from)
	b, _ := time.Parse(time.DateOnly, to)
	return int(b.Sub(a) / (24 * time.Hour))
}

package predict

import (
	"errors"
	"sort"
	"time"

	"babytracker/internal/stats"
)

// Minimum replays before a hit rate or an error is reported (docs/STATISTICS.md §9).
const (
	minBacktest           = 10
	minBacktestConfidence = 5
)

// BacktestInput replays the estimate for sleeps that started in the last Days days.
// Events must reach back Days + 32 days so that the first replays have their history.
type BacktestInput struct {
	Timezone string        `json:"timezone"`
	Now      time.Time     `json:"now"`
	Days     int           `json:"days"`
	Events   []stats.Event `json:"events"`
}

type BacktestLevel struct {
	Confidence string `json:"confidence"`
	Evaluated  int    `json:"evaluated"`
	Hits       int    `json:"hits"`
	HitRatePct *int   `json:"hit_rate_pct"`
}

type BacktestOutput struct {
	Days         int             `json:"days"`
	Evaluated    int             `json:"evaluated"`
	NoEstimate   int             `json:"no_estimate"`
	Hits         int             `json:"hits"`
	HitRatePct   *int            `json:"hit_rate_pct"`
	MedianErrorS *int            `json:"median_error_s"`
	ByConfidence []BacktestLevel `json:"by_confidence"`
}

// Backtest replays NextSleep at the end of every sleep that was followed by one starting
// in the period, and checks whether that next sleep started inside the window.
func Backtest(in BacktestInput) (BacktestOutput, error) {
	loc, err := time.LoadLocation(in.Timezone)
	if err != nil || in.Timezone == "" || in.Timezone == "Local" {
		return BacktestOutput{}, errors.New("predict: invalid timezone")
	}
	if in.Days < 1 || in.Days > 366 {
		return BacktestOutput{}, errors.New("predict: days out of range")
	}
	now := in.Now.UTC().Truncate(time.Second)
	local := now.In(loc)
	// Calendar arithmetic in the zone: the period starts at midnight, whatever the DST.
	from := time.Date(local.Year(), local.Month(), local.Day()-(in.Days-1), 0, 0, 0, 0, loc)

	levels := []string{"high", "moderate", "low"}
	byLevel := map[string]*BacktestLevel{}
	out := BacktestOutput{Days: in.Days, ByConfidence: make([]BacktestLevel, len(levels))}
	for i, level := range levels {
		out.ByConfidence[i].Confidence = level
		byLevel[level] = &out.ByConfidence[i]
	}

	var errorsS []int
	sessions := sessionsAsOf(in.Events, now)
	for i := 1; i < len(sessions); i++ {
		before, next := sessions[i-1], sessions[i]
		if before.End == nil || next.Start.Before(from) || next.Start.After(now) {
			continue
		}
		est, err := NextSleep(Input{Timezone: in.Timezone, Now: *before.End, Events: in.Events})
		if err != nil {
			return BacktestOutput{}, err
		}
		if est.Status != StatusOK {
			out.NoEstimate++
			continue
		}
		hit := !next.Start.Before(*est.WindowStart) && !next.Start.After(*est.WindowEnd)
		out.Evaluated++
		level := byLevel[*est.Confidence]
		level.Evaluated++
		if hit {
			out.Hits++
			level.Hits++
		}
		diff := next.Start.Sub(*est.Point)
		if diff < 0 {
			diff = -diff
		}
		errorsS = append(errorsS, int(diff/time.Second))
	}

	if out.Evaluated >= minBacktest {
		out.HitRatePct = percentOf(out.Hits, out.Evaluated)
		sort.Ints(errorsS)
		out.MedianErrorS = intPtr(medianSorted(errorsS))
	}
	for i := range out.ByConfidence {
		if l := &out.ByConfidence[i]; l.Evaluated >= minBacktestConfidence {
			l.HitRatePct = percentOf(l.Hits, l.Evaluated)
		}
	}
	return out, nil
}

// percentOf is 100·part/n rounded half up.
func percentOf(part, n int) *int { return intPtr((200*part + n) / (2 * n)) }

func intPtr(v int) *int { return &v }

// medianSorted is the type-7 median of sorted values, rounded half up as in docs/STATISTICS.md §2.
func medianSorted(sorted []int) int {
	n := len(sorted)
	if n%2 == 1 {
		return sorted[n/2]
	}
	lo, hi := sorted[n/2-1], sorted[n/2]
	return lo + (hi-lo+1)/2
}

package stats

import "time"

// summary groups the range's days into calendar weeks (Monday to Sunday) and calendar
// months, and gives each the same per-day means as the whole range, over its complete days
// (docs/STATISTICS.md §3, "Weeks and months"). Periods are cut at the range's ends, oldest first.
func (c *computation) summary(f Feeding, d Diapers, s Sleep) Summary {
	weekOf := func(t time.Time) string {
		// Days since Monday; calendar arithmetic, never 24-hour steps.
		back := (int(t.Weekday()) + 6) % 7
		return time.Date(t.Year(), t.Month(), t.Day()-back, 0, 0, 0, 0, c.loc).Format(dateLayout)
	}
	monthOf := func(t time.Time) string {
		return time.Date(t.Year(), t.Month(), 1, 0, 0, 0, 0, c.loc).Format(dateLayout)
	}
	return Summary{Weeks: c.periods(weekOf, f, d, s), Months: c.periods(monthOf, f, d, s)}
}

// periods splits the range into runs of consecutive days with the same key.
func (c *computation) periods(key func(time.Time) string, f Feeding, d Diapers, s Sleep) []Period {
	out := []Period{}
	first := 0
	for i := range c.days {
		last := i == len(c.days)-1
		if last || key(c.days[i+1].from) != key(c.days[i].from) {
			out = append(out, c.period(first, i, f, d, s))
			first = i + 1
		}
	}
	return out
}

func (c *computation) period(first, last int, f Feeding, d Diapers, s Sleep) Period {
	p := Period{Start: c.days[first].date, End: c.days[last].date}
	var ml, feedsX10, breast, sleep, diapersX10 []int
	for i := first; i <= last; i++ {
		if !c.days[i].complete {
			continue
		}
		p.CompleteDays++
		feeding := f.Daily[i]
		if feeding.Bottles > 0 {
			ml = append(ml, feeding.TotalMl)
		}
		if feeding.Feeds > 0 {
			feedsX10 = append(feedsX10, feeding.Feeds*10)
		}
		if feeding.Breastfeeds > 0 {
			breast = append(breast, feeding.BreastS)
		}
		if s.Daily[i].TotalS > 0 {
			sleep = append(sleep, s.Daily[i].TotalS)
		}
		if d.Daily[i].Total > 0 {
			diapersX10 = append(diapersX10, d.Daily[i].Total*10)
		}
	}
	p.AvgDailyMl = meanValue(ml, minDays)
	p.FeedsPerDayX10 = meanValue(feedsX10, minDays)
	p.AvgDailyBreastS = meanValue(breast, minDays)
	p.AvgSleepS = meanValue(sleep, minDays)
	p.DiapersPerDayX10 = meanValue(diapersX10, minDays)
	return p
}

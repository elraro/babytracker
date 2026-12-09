package eu.elraro.babytracker.stats

import java.time.LocalDate

/**
 * The range cut into calendar weeks (Monday to Sunday) and calendar months, each with the
 * range's per-day means over its complete days (docs/STATISTICS.md §3, "Weeks and months").
 * [dates] and [complete] describe the range's days, oldest first; the daily lists match them.
 */
internal fun summaryOf(
    dates: List<LocalDate>,
    complete: List<Boolean>,
    feeding: Feeding,
    diapers: Diapers,
    sleep: Sleep,
): Summary {
    // Monday of the week: java.time numbers Monday 1 … Sunday 7 in every locale.
    val week = { date: LocalDate -> date.minusDays(date.dayOfWeek.value - 1L) }
    val month = { date: LocalDate -> date.withDayOfMonth(1) }
    val periods = { key: (LocalDate) -> LocalDate ->
        val out = mutableListOf<Period>()
        var first = 0
        for (i in dates.indices) {
            if (i == dates.lastIndex || key(dates[i + 1]) != key(dates[i])) {
                out += period(first..i, dates, complete, feeding, diapers, sleep)
                first = i + 1
            }
        }
        out.toList()
    }
    return Summary(weeks = periods(week), months = periods(month))
}

private fun period(
    span: IntRange,
    dates: List<LocalDate>,
    complete: List<Boolean>,
    feeding: Feeding,
    diapers: Diapers,
    sleep: Sleep,
): Period {
    val days = span.filter { complete[it] }
    val fed = days.map { feeding.daily[it] }
    return Period(
        start = dates[span.first].toString(),
        end = dates[span.last].toString(),
        completeDays = days.size,
        feedsPerDayX10 = meanValue(fed.filter { it.feeds > 0 }.map { it.feeds * TENTHS }, MIN_DAYS),
        avgDailyMl = meanValue(fed.filter { it.bottles > 0 }.map { it.totalMl }, MIN_DAYS),
        avgDailyBreastS = meanValue(fed.filter { it.breastfeeds > 0 }.map { it.breastS }, MIN_DAYS),
        avgSleepS = meanValue(days.map { sleep.daily[it].totalS }.filter { it > 0 }, MIN_DAYS),
        diapersPerDayX10 =
            meanValue(
                days.map { diapers.daily[it].total }.filter { it > 0 }.map { it * TENTHS },
                MIN_DAYS,
            ),
    )
}

private const val TENTHS = 10

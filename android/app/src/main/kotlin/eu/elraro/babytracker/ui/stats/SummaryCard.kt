package eu.elraro.babytracker.ui.stats

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.stats.Period
import eu.elraro.babytracker.stats.Summary
import eu.elraro.babytracker.ui.common.Formatters
import java.time.LocalDate

/** Ranges at least this long are summarised by month; shorter ones by week. */
internal const val MONTHLY_FROM_DAYS = 90

/**
 * The range week by week (or month by month for long ranges): the per-day means of each
 * period, computed by the statistics engine (docs/STATISTICS.md §3). A dash is a value
 * below its minimum sample, explained under the table; never a zero.
 */
@Composable
internal fun SummaryCard(
    summary: Summary,
    days: Int,
    formatters: Formatters,
) {
    val monthly = days >= MONTHLY_FROM_DAYS
    // A period without a complete day yet (the current week) has nothing to show.
    val periods = (if (monthly) summary.months else summary.weeks).filter { it.completeDays > 0 }
    // A single period repeats the cards above.
    if (periods.size < 2) return
    val columns = columns(periods)
    StatsCard(if (monthly) R.string.stats_summary_months else R.string.stats_summary_weeks) {
        Text(
            stringResource(R.string.stats_avg_per_day),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            columns.forEach { column ->
                Text(
                    stringResource(column.label),
                    modifier = Modifier.weight(column.weight),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                )
            }
        }
        // Newest first, as the cards above describe the end of the range.
        periods.asReversed().forEach { period ->
            HorizontalDivider()
            PeriodRow(period, columns, monthly, formatters)
        }
        Text(
            stringResource(R.string.stats_summary_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PeriodRow(
    period: Period,
    columns: List<SummaryColumn>,
    monthly: Boolean,
    formatters: Formatters,
) {
    val start = LocalDate.parse(period.start)
    val end = LocalDate.parse(period.end)
    val name =
        if (monthly) {
            formatters.monthYear(start)
        } else {
            stringResource(R.string.stats_summary_span, formatters.dayMonth(start), formatters.dayMonth(end))
        }
    val values = columns.map { it.value(period, formatters) }
    val notEnough = stringResource(R.string.stats_not_enough)
    val spoken =
        columns.zip(values).map { (column, value) ->
            stringResource(R.string.stats_summary_spoken_value, stringResource(column.label), value ?: notEnough)
        }
    // Read as one item: "1–7 Mar. Feeds: 6.2. Bottle ml: 780…"
    val description =
        stringResource(
            R.string.stats_summary_spoken,
            name,
            spoken.joinToString(stringResource(R.string.stats_summary_spoken_separator)),
        )
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) { contentDescription = description }) {
        Text(name, style = MaterialTheme.typography.labelLarge)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            columns.zip(values).forEach { (column, value) ->
                Text(
                    value ?: stringResource(R.string.stats_summary_missing),
                    modifier = Modifier.weight(column.weight),
                    maxLines = 1,
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        if (value ==
                            null
                        ) {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    textAlign = TextAlign.End,
                )
            }
        }
    }
}

/** One column of the table; bottle and breast columns only when some period has them. */
private class SummaryColumn(
    @param:StringRes val label: Int,
    val weight: Float = 1f,
    val value: @Composable (Period, Formatters) -> String?,
)

/** "11 h 40": the column header says what it is, so the table stays on one line. */
@Composable
private fun compactDuration(seconds: Int): String {
    val minutes = seconds / SUMMARY_SECONDS_PER_MINUTE
    return stringResource(
        R.string.stats_summary_hours_minutes,
        minutes / SUMMARY_MINUTES_PER_HOUR,
        minutes % SUMMARY_MINUTES_PER_HOUR,
    )
}

private const val SUMMARY_SECONDS_PER_MINUTE = 60
private const val SUMMARY_MINUTES_PER_HOUR = 60
private const val WIDE = 1.3f

private fun columns(periods: List<Period>): List<SummaryColumn> =
    listOfNotNull(
        SummaryColumn(R.string.stats_summary_feeds) { p, f -> p.feedsPerDayX10.value?.let(f::tenths) },
        SummaryColumn(R.string.stats_summary_bottle_ml) { p, _ -> p.avgDailyMl.value?.let { ml(it) } }
            .takeIf { periods.any { it.avgDailyMl.sampleSize > 0 } },
        SummaryColumn(R.string.stats_summary_breast) { p, _ -> p.avgDailyBreastS.value?.let { seconds(it) } }
            .takeIf { periods.any { it.avgDailyBreastS.sampleSize > 0 } },
        SummaryColumn(R.string.stats_summary_sleep, WIDE) { p, _ -> p.avgSleepS.value?.let { compactDuration(it) } },
        SummaryColumn(R.string.stats_summary_diapers) { p, f -> p.diapersPerDayX10.value?.let(f::tenths) },
    )

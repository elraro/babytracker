package eu.elraro.babytracker.ui.stats

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import eu.elraro.babytracker.R
import eu.elraro.babytracker.stats.Feeding
import eu.elraro.babytracker.ui.common.Formatters

@Composable
internal fun FeedingCard(
    feeding: Feeding,
    formatters: Formatters,
    onOpenDayByDay: () -> Unit,
) {
    StatsCard(R.string.stats_feeding) {
        // With breastfeeding, feeds lead and millilitres are what the bottles add.
        val breast = feeding.breastfeeds > 0
        val bottles = feeding.bottles > 0 || !breast
        FeedTotal(R.string.stats_today, feeding.todayFeeds, feeding.todayMl, breast)
        FeedTotal(R.string.stats_total_in_range, feeding.feeds, feeding.totalMl, breast)
        if (bottles) {
            Figure(
                stringResource(if (breast) R.string.stats_bottle_ml_per_day else R.string.stats_avg_per_day),
                feeding.avgDailyMl.value?.let { ml(it) },
            )
        }
        Figure(stringResource(R.string.stats_feeds_per_day), feeding.feedsPerDayX10.value?.let(formatters::tenths))
        if (bottles) BottleAmount(feeding)
        Figure(stringResource(R.string.stats_time_between_feeds), typicalDuration(feeding.intervalS))
        if (feeding.breastfeeds > 0) BreastFigures(feeding)
        if (bottles) {
            BarChart(
                title = stringResource(R.string.stats_chart_daily_ml),
                bars = feeding.daily.map { Bar(it.totalMl.toFloat(), dayLabel(it.date, formatters)) },
                formatValue = { ml(it.toInt()) },
            )
            BarChart(
                title = stringResource(R.string.stats_chart_by_hour),
                bars =
                    feeding.byHour.map {
                        Bar(
                            it.totalMl.toFloat(),
                            formatters.timeOfDay(it.hour * SECONDS_PER_MINUTE),
                        )
                    },
                formatValue = { ml(it.toInt()) },
            )
        }
        DayByDayButton(R.string.day_chart_open_bottles, onOpenDayByDay)
    }
}

@Composable
private fun FeedTotal(
    @StringRes label: Int,
    feeds: Int,
    totalMl: Int,
    breast: Boolean,
) {
    val count = pluralStringResource(R.plurals.stats_feeds, feeds, feeds)
    if (breast) {
        Figure(
            label = stringResource(label),
            value = count,
            detail = if (totalMl > 0) stringResource(R.string.stats_ml_from_bottles, ml(totalMl)) else null,
        )
    } else {
        Figure(label = stringResource(label), value = ml(totalMl), detail = count)
    }
}

@Composable
private fun BottleAmount(feeding: Feeding) {
    val mean = feeding.amountMl.mean
    val median = feeding.amountMl.median
    Figure(
        label = stringResource(R.string.stats_amount_per_feed),
        value =
            if (mean != null &&
                median != null
            ) {
                stringResource(R.string.stats_mean_and_median, ml(mean), ml(median))
            } else {
                null
            },
    )
}

/** Shown once a breastfeed is recorded: the time at the breast and what counts as a feed. */
@Composable
private fun BreastFigures(feeding: Feeding) {
    Figure(
        label = stringResource(R.string.stats_breast_in_range),
        value = seconds(feeding.breastS),
        detail = pluralStringResource(R.plurals.stats_breastfeeds, feeding.breastfeeds, feeding.breastfeeds),
    )
    Figure(stringResource(R.string.stats_breast_per_day), feeding.avgDailyBreastS.value?.let { seconds(it) })
    Figure(stringResource(R.string.stats_breastfeed_length), typicalDuration(feeding.breastfeedS))
    Text(
        text = stringResource(R.string.stats_feeds_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

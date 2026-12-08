package eu.elraro.babytracker.ui.stats

import androidx.annotation.StringRes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import eu.elraro.babytracker.R
import eu.elraro.babytracker.stats.Range
import eu.elraro.babytracker.stats.Trend
import eu.elraro.babytracker.stats.Trends
import eu.elraro.babytracker.ui.common.Formatters
import java.time.LocalDate

/**
 * The first and second half of the period side by side, and whether the measure moved
 * steadily with time (docs/STATISTICS.md §8). Worded as a description of the records.
 */
@Composable
internal fun TrendsCard(
    trends: Trends,
    range: Range,
    formatters: Formatters,
) {
    StatsCard(R.string.stats_trends) {
        if (trends.halfDays == 0) {
            Muted(stringResource(R.string.stats_trends_short_range))
            return@StatsCard
        }
        val shown = trends.metrics.filter { it.first != null && it.second != null && label(it.metric) != null }
        if (shown.isEmpty()) {
            Muted(stringResource(R.string.stats_not_enough))
            return@StatsCard
        }
        // Complete days are the first ones of the range; only the last day can be in progress.
        val start = LocalDate.parse(range.start)
        val half = trends.halfDays.toLong()
        val complete = range.completeDays.toLong()
        Muted(
            stringResource(
                R.string.stats_trends_halves,
                formatters.dayMonth(start),
                formatters.dayMonth(start.plusDays(half - 1)),
                formatters.dayMonth(start.plusDays(complete - half)),
                formatters.dayMonth(start.plusDays(complete - 1)),
            ),
        )
        shown.forEach { TrendRow(it, formatters) }
        Muted(stringResource(R.string.stats_trends_caution))
    }
}

@Composable
private fun TrendRow(
    trend: Trend,
    formatters: Formatters,
) {
    val label = label(trend.metric) ?: return
    val direction =
        when (trend.direction) {
            Trend.UP -> R.string.stats_trend_up
            Trend.DOWN -> R.string.stats_trend_down
            else -> R.string.stats_trend_none
        }
    Figure(
        label = stringResource(label),
        value =
            stringResource(
                R.string.stats_trend_value,
                trendValue(trend.metric, trend.first ?: return, formatters),
                trendValue(trend.metric, trend.second ?: return, formatters),
            ),
        detail =
            stringResource(
                R.string.stats_trend_detail,
                stringResource(direction),
                pluralStringResource(R.plurals.stats_trend_days, trend.sampleSize, trend.sampleSize),
            ),
    )
}

@Composable
private fun trendValue(
    metric: String,
    value: Int,
    formatters: Formatters,
): String =
    when {
        metric.endsWith("_s") -> seconds(value)
        metric == "daily_intake_ml" || metric == "ml_per_feed" -> ml(value)
        else -> formatters.integer(value)
    }

@StringRes
private fun label(metric: String): Int? =
    when (metric) {
        "daily_sleep_s" -> R.string.stats_change_sleep
        "night_sleep_s" -> R.string.stats_trend_night_sleep
        "day_sleep_s" -> R.string.stats_trend_day_sleep
        "naps_per_day" -> R.string.stats_trend_naps
        "wake_window_median_s" -> R.string.stats_change_wake
        "daily_intake_ml" -> R.string.stats_change_intake
        "feeds_per_day" -> R.string.stats_trend_feeds
        "ml_per_feed" -> R.string.stats_trend_ml_per_feed
        else -> null
    }

@Composable
private fun Muted(text: String) {
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

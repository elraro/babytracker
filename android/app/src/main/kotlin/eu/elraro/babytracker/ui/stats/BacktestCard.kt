package eu.elraro.babytracker.ui.stats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import eu.elraro.babytracker.R
import eu.elraro.babytracker.stats.BacktestLevel
import eu.elraro.babytracker.stats.BacktestOutput

/**
 * How often the next sleep started inside the window Today would have shown at the time
 * (docs/STATISTICS.md §9, backtest), with what that share can be expected to be.
 */
@Composable
internal fun BacktestCard(backtest: BacktestOutput) {
    StatsCard(R.string.stats_backtest) {
        val rate = backtest.hitRatePct
        val median = backtest.medianErrorS
        if (rate == null || median == null) {
            Figure(
                label = stringResource(R.string.stats_backtest_inside),
                value = null,
                detail =
                    pluralStringResource(R.plurals.stats_backtest_so_far, backtest.evaluated, backtest.evaluated),
            )
            return@StatsCard
        }
        Figure(
            label = stringResource(R.string.stats_backtest_inside),
            value = stringResource(R.string.stats_percent, rate),
            detail = stringResource(R.string.stats_backtest_of, backtest.hits, backtest.evaluated),
        )
        Figure(stringResource(R.string.stats_backtest_error), seconds(median))
        backtest.byConfidence.filter { it.hitRatePct != null }.forEach { LevelRow(it) }
        Text(
            text = stringResource(R.string.stats_backtest_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun LevelRow(level: BacktestLevel) {
    val label =
        when (level.confidence) {
            "high" -> R.string.stats_backtest_high
            "moderate" -> R.string.stats_backtest_moderate
            else -> R.string.stats_backtest_low
        }
    Figure(
        label = stringResource(label),
        value = stringResource(R.string.stats_percent, level.hitRatePct ?: return),
        detail = stringResource(R.string.stats_backtest_of, level.hits, level.evaluated),
    )
}

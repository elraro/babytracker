package eu.elraro.babytracker.ui.stats

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.GrowthMeasure
import kotlin.math.roundToInt

/** What the growth card adds about the WHO standards (docs/STATISTICS.md §10). */
internal class GrowthNotes(
    val percentiles: Map<GrowthMeasure, Double>,
    val sexMissing: Boolean,
)

/** "measured on … · WHO percentile 45", or [detail] alone without a percentile. */
@Composable
internal fun withPercentile(
    detail: String,
    percentile: Double?,
): String {
    percentile ?: return detail
    val rounded = percentile.roundToInt()
    val text =
        when {
            rounded < 1 -> stringResource(R.string.growth_percentile_below)
            rounded > MAX_SHOWN -> stringResource(R.string.growth_percentile_above)
            else -> stringResource(R.string.growth_percentile, rounded)
        }
    return stringResource(R.string.growth_detail_and_percentile, detail, text)
}

/** Explains the percentiles neutrally, or how to get them. */
@Composable
internal fun GrowthNote(notes: GrowthNotes) {
    val text =
        when {
            notes.percentiles.isNotEmpty() -> R.string.growth_percentile_note
            notes.sexMissing -> R.string.growth_percentile_needs_sex
            else -> return
        }
    Text(
        text = stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private const val MAX_SHOWN = 99

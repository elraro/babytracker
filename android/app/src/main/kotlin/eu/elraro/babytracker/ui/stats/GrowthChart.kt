package eu.elraro.babytracker.ui.stats

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.GrowthCurve
import eu.elraro.babytracker.domain.GrowthMeasure
import eu.elraro.babytracker.ui.common.Formatters
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The baby's measurements over the WHO percentile lines 3, 15, 50, 85 and 97 for age and
 * sex (docs/STATISTICS.md §10). The lines are thin and muted, the measurements are the one
 * coloured series; a chip picks weight, length or head. Tapping near a measurement names
 * it in the header. A screen reader gets one description: what is drawn and the latest
 * measurement.
 */
@Composable
internal fun GrowthCurvesChart(
    curves: Map<GrowthMeasure, GrowthCurve>,
    formatters: Formatters,
) {
    if (curves.isEmpty()) return
    var chosen by rememberSaveable { mutableStateOf(curves.keys.first()) }
    val curve = curves[chosen] ?: curves.values.first()
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (curves.size > 1) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                curves.keys.forEach { measure ->
                    FilterChip(
                        selected = measure == curve.measure,
                        onClick = { chosen = measure },
                        label = { Text(stringResource(measureLabel(measure))) },
                    )
                }
            }
        }
        CurveChart(curve, formatters)
    }
}

@Composable
private fun CurveChart(
    curve: GrowthCurve,
    formatters: Formatters,
) {
    var selected by remember(curve) { mutableStateOf<Int?>(null) }
    val latest = curve.points.last()
    val title = stringResource(chartTitle(curve.measure))
    val description =
        stringResource(
            R.string.growth_curves_description,
            title,
            formatValue(curve.measure, latest.second, formatters),
            ageText(latest.first),
        )
    val lineColor = MaterialTheme.colorScheme.onSurfaceVariant
    val pointColor = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    val low = curve.lowest
    val high = curve.highest
    val span = curve.ages.last().toFloat()
    val measurer = rememberTextMeasurer()
    val labelStyle = MaterialTheme.typography.labelSmall.copy(color = lineColor)

    Column(
        modifier = Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val point = selected?.let { curve.points.getOrNull(it) }
            Text(
                if (point == null) {
                    formatValue(curve.measure, high, formatters)
                } else {
                    stringResource(
                        R.string.stats_chart_selected,
                        ageText(point.first),
                        formatValue(curve.measure, point.second, formatters),
                    )
                },
                style = MaterialTheme.typography.labelLarge,
                color = if (point == null) MaterialTheme.colorScheme.onSurfaceVariant else pointColor,
            )
        }
        Canvas(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .height(CHART_HEIGHT.dp)
                    .pointerInput(curve) {
                        detectTapGestures { offset ->
                            val day = offset.x / (size.width - LABEL_SPACE.dp.toPx()) * span
                            val nearest = curve.points.indices.minByOrNull { abs(curve.points[it].first - day) }
                            selected = if (selected == nearest) null else nearest
                        }
                    },
        ) {
            // Room on the right for the percentile of each line.
            val plotWidth = size.width - LABEL_SPACE.dp.toPx()

            fun x(age: Int) = age / span * plotWidth

            fun y(value: Double) = (size.height * (1 - (value - low) / (high - low))).toFloat()
            curve.lines.forEach { (percentile, values) ->
                val path = Path()
                curve.ages.forEachIndexed { i, age ->
                    if (i == 0) path.moveTo(x(age), y(values[i])) else path.lineTo(x(age), y(values[i]))
                }
                val median = percentile == MEDIAN
                drawPath(
                    path,
                    lineColor,
                    alpha = if (median) MEDIAN_ALPHA else LINE_ALPHA,
                    style = Stroke(width = (if (median) 2 else 1).dp.toPx()),
                )
                val label = measurer.measure(percentile.toString(), labelStyle)
                drawText(
                    label,
                    topLeft = Offset(plotWidth + 4.dp.toPx(), y(values.last()) - label.size.height / 2f),
                )
            }
            val path = Path()
            curve.points.forEachIndexed { i, (age, value) ->
                if (i == 0) path.moveTo(x(age), y(value)) else path.lineTo(x(age), y(value))
            }
            drawPath(path, pointColor, style = Stroke(width = 2.dp.toPx()))
            curve.points.forEachIndexed { i, (age, value) ->
                val centre = Offset(x(age), y(value))
                val radius = (if (i == selected) SELECTED_RADIUS else RADIUS).dp.toPx()
                // A ring in the surface colour keeps overlapping points apart.
                drawCircle(surface, radius + 2.dp.toPx(), centre)
                drawCircle(pointColor, radius, centre)
            }
        }
        Row(Modifier.fillMaxWidth().padding(end = LABEL_SPACE.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                stringResource(R.string.growth_age_birth),
                style = MaterialTheme.typography.labelSmall,
                color = lineColor,
            )
            listOf(curve.ages.last() / 2, curve.ages.last()).forEach {
                Text(ageText(it), style = MaterialTheme.typography.labelSmall, color = lineColor)
            }
        }
        Legend(pointColor, lineColor)
    }
}

@Composable
private fun Legend(
    pointColor: androidx.compose.ui.graphics.Color,
    lineColor: androidx.compose.ui.graphics.Color,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).background(pointColor, CircleShape))
            Text(
                stringResource(R.string.growth_curves_measurements),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.width(12.dp).height(2.dp).background(lineColor))
            Text(
                stringResource(R.string.growth_curves_lines),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

/** "3 months", or "12 days" in the first month. */
@Composable
private fun ageText(days: Int): String {
    val months = (days / DAYS_PER_MONTH).roundToInt()
    return if (days < FIRST_MONTH_DAYS) {
        pluralStringResource(R.plurals.growth_age_days, days, days)
    } else {
        pluralStringResource(R.plurals.growth_age_months, months, months)
    }
}

private fun measureLabel(measure: GrowthMeasure) =
    when (measure) {
        GrowthMeasure.WEIGHT -> R.string.growth_weight
        GrowthMeasure.LENGTH -> R.string.growth_height
        GrowthMeasure.HEAD -> R.string.growth_head
    }

private fun chartTitle(measure: GrowthMeasure) =
    when (measure) {
        GrowthMeasure.WEIGHT -> R.string.growth_curves_weight
        GrowthMeasure.LENGTH -> R.string.growth_curves_length
        GrowthMeasure.HEAD -> R.string.growth_curves_head
    }

@Composable
private fun formatValue(
    measure: GrowthMeasure,
    value: Double,
    formatters: Formatters,
): String =
    when (measure) {
        GrowthMeasure.WEIGHT ->
            stringResource(
                R.string.value_weight_kg,
                formatters.kilograms((value * GRAMS).roundToInt()),
            )
        else -> stringResource(R.string.value_length_cm, formatters.centimetres((value * MM).roundToInt()))
    }

private const val CHART_HEIGHT = 180
private const val LABEL_SPACE = 24
private const val MEDIAN = 50
private const val MEDIAN_ALPHA = 0.7f
private const val LINE_ALPHA = 0.35f
private const val RADIUS = 4
private const val SELECTED_RADIUS = 6
private const val DAYS_PER_MONTH = 30.4375
private const val FIRST_MONTH_DAYS = 31
private const val GRAMS = 1000.0
private const val MM = 10.0

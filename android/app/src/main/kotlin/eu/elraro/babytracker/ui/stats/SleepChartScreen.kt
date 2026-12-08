package eu.elraro.babytracker.ui.stats

import android.content.res.Resources
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.ChartDay
import eu.elraro.babytracker.domain.ChartSpan
import eu.elraro.babytracker.ui.common.EmptyState
import eu.elraro.babytracker.ui.common.Formatters
import eu.elraro.babytracker.ui.common.SharedFiles
import eu.elraro.babytracker.ui.common.durationText
import eu.elraro.babytracker.ui.common.rememberFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Duration

private const val DAY_S = 24 * 60 * 60f
private const val SECONDS_PER_HOUR = 3600
private const val TENTHS = 10
private const val HOURS_PER_TICK = 6
private val DATE_WIDTH = 60.dp
private val TOTAL_WIDTH = 52.dp
private val ROW_HEIGHT = 32.dp

/** The colours of the chart: theme roles only, so light, dark and dynamic colour all work. */
private class ChartColors(
    val sleep: Color,
    val awake: Color,
    val bottle: Color,
    val wet: Color,
    val dirty: Color,
    val track: Color,
    val grid: Color,
)

@Composable
private fun chartColors() =
    ChartColors(
        sleep = MaterialTheme.colorScheme.primary,
        // A container role: lighter than primary in the light theme and darker in the dark one.
        awake = MaterialTheme.colorScheme.tertiaryContainer,
        bottle = MaterialTheme.colorScheme.onSurface,
        // Wet and dirty also differ in position (upper and lower half), not only in colour.
        wet = MaterialTheme.colorScheme.primary,
        dirty = MaterialTheme.colorScheme.tertiary,
        track = MaterialTheme.colorScheme.surfaceVariant,
        grid = MaterialTheme.colorScheme.outlineVariant,
    )

@Composable
fun SleepChartScreen(
    initialMode: ChartMode,
    onBack: () -> Unit,
    viewModel: SleepChartViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    var mode by rememberSaveable { mutableStateOf(initialMode) }
    SleepChartContent(state, mode, onMode = { mode = it }, onBack = onBack)
}

/**
 * Every day since the first record as a row of the 24 hours, newest day first, grouped by
 * months of age: sleep and time awake between sleeps, bottles, or diapers. Tapping a day
 * shows its totals under it.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SleepChartContent(
    state: SleepChartUiState,
    mode: ChartMode,
    onMode: (ChartMode) -> Unit,
    onBack: () -> Unit,
) {
    val share = rememberShareImage(state.days, mode)
    Scaffold(
        snackbarHost = { SnackbarHost(share.snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.sleep_chart_title)) },
                actions = {
                    if (state.days.isNotEmpty()) {
                        IconButton(onClick = share.start, enabled = !share.working) {
                            Icon(
                                imageVector = Icons.Outlined.Share,
                                contentDescription = stringResource(R.string.sleep_chart_share),
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Outlined.ArrowBack,
                            contentDescription = stringResource(R.string.action_back),
                        )
                    }
                },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding)) {
            ModeRow(mode, onMode)
            when {
                state.loading -> Unit
                state.days.isEmpty() ->
                    EmptyState(Icons.Outlined.Bedtime, R.string.stats_empty_title, R.string.sleep_chart_empty)
                else -> ChartList(state.days, mode, Modifier)
            }
        }
    }
}

@Composable
private fun ModeRow(
    mode: ChartMode,
    onMode: (ChartMode) -> Unit,
) {
    Row(
        modifier = Modifier.padding(horizontal = 16.dp).selectableGroup(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ChartMode.entries.forEach { option ->
            FilterChip(
                selected = option == mode,
                onClick = { onMode(option) },
                label = { Text(stringResource(option.label)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

private val ChartMode.label: Int
    get() =
        when (this) {
            ChartMode.SLEEP -> R.string.day_chart_mode_sleep
            ChartMode.BOTTLES -> R.string.day_chart_mode_bottles
            ChartMode.DIAPERS -> R.string.day_chart_mode_diapers
        }

/** The share button's state: busy while the image is drawn and written. */
private class ShareImage(
    val start: () -> Unit,
    val working: Boolean,
    val snackbar: SnackbarHostState,
)

/**
 * Draws [days] as an image in the colours and language on screen and opens the share sheet.
 * Only the user's choice of app sends it anywhere.
 */
@Composable
private fun rememberShareImage(
    days: List<ChartDay>,
    mode: ChartMode,
): ShareImage {
    val context = LocalContext.current
    val resources = LocalResources.current
    val formatters = rememberFormatters()
    val colors = imageColors()
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var working by remember { mutableStateOf(false) }
    val error = stringResource(R.string.sleep_chart_share_error)
    val title = stringResource(R.string.sleep_chart_share_title)
    val start: () -> Unit = {
        working = true
        scope.launch {
            val text = imageText(resources, formatters, days.size, mode, colors)
            val bitmap = withContext(Dispatchers.Default) { SleepChartImage.render(days, mode, text, colors) }
            val uri = ChartShare.write(context, bitmap, "day-by-day-${mode.name.lowercase()}.png")
            working = false
            val opened = uri != null && SharedFiles.share(context, uri, ChartShare.MIME_TYPE, title)
            if (!opened) snackbar.showSnackbar(error)
        }
    }
    return ShareImage(start, working, snackbar)
}

@Composable
private fun imageColors(): ChartImageColors {
    val scheme = MaterialTheme.colorScheme
    val chart = chartColors()
    return ChartImageColors(
        background = scheme.surface.toArgb(),
        text = scheme.onSurface.toArgb(),
        muted = scheme.onSurfaceVariant.toArgb(),
        heading = scheme.primary.toArgb(),
        track = chart.track.toArgb(),
        grid = chart.grid.toArgb(),
        marks =
            MarkColors(
                sleep = chart.sleep.toArgb(),
                awake = chart.awake.toArgb(),
                bottle = chart.bottle.toArgb(),
                wet = chart.wet.toArgb(),
                dirty = chart.dirty.toArgb(),
            ),
    )
}

/** The image's words, read from [resources] so that they follow the app's language. */
private fun imageText(
    resources: Resources,
    formatters: Formatters,
    dayCount: Int,
    mode: ChartMode,
    colors: ChartImageColors,
): ChartImageText {
    val note = resources.getString(noteOf(mode))
    val max = SleepChartImage.MAX_DAYS
    val legend =
        legendOf(mode).map { item ->
            val color =
                when (item.mark) {
                    Mark.SLEEP -> colors.marks.sleep
                    Mark.AWAKE -> colors.marks.awake
                    Mark.BOTTLE_DOT -> colors.marks.bottle
                    Mark.BOTTLE_BAR -> colors.marks.sleep
                    Mark.WET -> colors.marks.wet
                    Mark.DIRTY -> colors.marks.dirty
                }
            val shape = if (item.mark.isDot) LegendShape.DOT else LegendShape.BAR
            ImageLegend(resources.getString(item.label), color, shape)
        }
    return ChartImageText(
        title = resources.getString(R.string.sleep_chart_title) + " · " + resources.getString(mode.label),
        legend = legend,
        hours = (0 until HOURS_PER_DAY step HOURS_PER_TICK).map(formatters::hour),
        note =
            if (dayCount > max) {
                note + " " + resources.getQuantityString(R.plurals.sleep_chart_image_limited, max, max)
            } else {
                note
            },
        month = { resources.getQuantityString(R.plurals.sleep_chart_age, it, it) },
        date = formatters::dayMonth,
        total = { day -> totalText(resources, formatters, mode, day) },
    )
}

private fun noteOf(mode: ChartMode): Int =
    if (mode ==
        ChartMode.SLEEP
    ) {
        R.string.sleep_chart_note
    } else {
        R.string.day_chart_note
    }

/** The figure at the end of a row. */
private fun totalText(
    resources: Resources,
    formatters: Formatters,
    mode: ChartMode,
    day: ChartDay,
): String =
    when (mode) {
        ChartMode.SLEEP -> resources.getString(R.string.sleep_chart_hours, formatters.tenths(hoursX10(day.sleepS)))
        ChartMode.BOTTLES -> resources.getString(R.string.day_chart_ml, day.bottleMl)
        ChartMode.DIAPERS -> formatters.integer(day.diapers.size)
    }

private enum class Mark(
    val isDot: Boolean,
) {
    SLEEP(false),
    AWAKE(false),
    BOTTLE_DOT(true),
    BOTTLE_BAR(false),
    WET(true),
    DIRTY(true),
}

private class LegendEntry(
    val label: Int,
    val mark: Mark,
)

private fun legendOf(mode: ChartMode): List<LegendEntry> =
    when (mode) {
        ChartMode.SLEEP ->
            listOf(
                LegendEntry(R.string.sleep_chart_legend_sleep, Mark.SLEEP),
                LegendEntry(R.string.sleep_chart_legend_awake, Mark.AWAKE),
                LegendEntry(R.string.sleep_chart_legend_bottle, Mark.BOTTLE_DOT),
            )
        ChartMode.BOTTLES -> listOf(LegendEntry(R.string.day_chart_legend_bottle_amount, Mark.BOTTLE_BAR))
        ChartMode.DIAPERS ->
            listOf(
                LegendEntry(R.string.day_chart_legend_wet, Mark.WET),
                LegendEntry(R.string.day_chart_legend_dirty, Mark.DIRTY),
            )
    }

@Composable
private fun ChartList(
    days: List<ChartDay>,
    mode: ChartMode,
    modifier: Modifier,
) {
    val formatters = rememberFormatters()
    val colors = chartColors()
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    // Bottles are drawn as tall as their share of the largest bottle on the chart.
    val largestBottle =
        remember(days) { days.maxOfOrNull { day -> day.bottles.maxOfOrNull { it.ml } ?: 0 }?.coerceAtLeast(1) ?: 1 }
    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Legend(mode, colors)
            HourAxis(formatters)
        }
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 16.dp),
        ) {
            days.forEachIndexed { index, day ->
                if (index == 0 || days[index - 1].ageMonths != day.ageMonths) monthHeader(day)
                item(key = day.date.toString()) {
                    val date = day.date.toString()
                    DayRow(RowData(day, mode, largestBottle), formatters, colors, selected = selected == date) {
                        selected = if (selected == date) null else date
                    }
                }
            }
            item {
                Text(
                    text = stringResource(noteOf(mode)),
                    modifier = Modifier.padding(top = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

private fun LazyListScope.monthHeader(day: ChartDay) {
    // A month of age lies in one block of rows, so its first row (the newest) keys it.
    stickyHeader(key = "age-${day.ageMonths}") {
        Text(
            text = pluralStringResource(R.plurals.sleep_chart_age, day.ageMonths, day.ageMonths),
            modifier =
                Modifier
                    .fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surface)
                    .padding(top = 12.dp, bottom = 4.dp)
                    .semantics { heading() },
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun Legend(
    mode: ChartMode,
    colors: ChartColors,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        legendOf(mode).forEach { entry ->
            val color =
                when (entry.mark) {
                    Mark.SLEEP, Mark.BOTTLE_BAR -> colors.sleep
                    Mark.AWAKE -> colors.awake
                    Mark.BOTTLE_DOT -> colors.bottle
                    Mark.WET -> colors.wet
                    Mark.DIRTY -> colors.dirty
                }
            LegendItem(entry.label) {
                if (entry.mark.isDot) {
                    val radius = if (entry.mark == Mark.BOTTLE_DOT) BOTTLE_DOT else DIAPER_DOT
                    Box(Modifier.size(radius * 2).background(color, CircleShape))
                } else {
                    Swatch(color)
                }
            }
        }
    }
}

@Composable
private fun LegendItem(
    label: Int,
    mark: @Composable () -> Unit,
) {
    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
        mark()
        Text(stringResource(label), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Swatch(color: Color) {
    Box(Modifier.size(width = 16.dp, height = 10.dp).background(color, MaterialTheme.shapes.extraSmall))
}

/** Hour labels, each starting at its tick (every 6 hours) over the rows' tracks. */
@Composable
private fun HourAxis(formatters: Formatters) {
    Row(modifier = Modifier.fillMaxWidth().clearAndSetSemantics {}) {
        Spacer(Modifier.width(DATE_WIDTH))
        Row(modifier = Modifier.weight(1f)) {
            for (hour in 0 until HOURS_PER_DAY step HOURS_PER_TICK) {
                Text(
                    text = formatters.hour(hour),
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.width(TOTAL_WIDTH))
    }
}

private class RowData(
    val day: ChartDay,
    val mode: ChartMode,
    val largestBottle: Int,
)

@Composable
private fun detailText(
    day: ChartDay,
    mode: ChartMode,
): String {
    val bottles = pluralStringResource(R.plurals.sleep_chart_bottles, day.bottles.size, day.bottles.size, day.bottleMl)
    return when (mode) {
        ChartMode.SLEEP ->
            stringResource(
                R.string.sleep_chart_detail,
                durationText(Duration.ofSeconds(day.sleepS.toLong())),
                pluralStringResource(R.plurals.stats_naps, day.naps, day.naps),
                bottles,
            )
        ChartMode.BOTTLES -> bottles
        ChartMode.DIAPERS -> {
            val count = day.diapers.size
            stringResource(
                R.string.day_chart_detail_pair,
                pluralStringResource(R.plurals.day_chart_diapers, count, count),
                stringResource(
                    R.string.stats_diaper_breakdown,
                    day.diapers.count { it.wet && !it.dirty },
                    day.diapers.count { it.dirty && !it.wet },
                    day.diapers.count { it.wet && it.dirty },
                ),
            )
        }
    }
}

@Composable
private fun DayRow(
    row: RowData,
    formatters: Formatters,
    colors: ChartColors,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val day = row.day
    val detail = detailText(day, row.mode)
    val resources = LocalResources.current
    val description = stringResource(R.string.sleep_chart_row_description, formatters.date(day.date), detail)
    Column(
        modifier =
            Modifier
                .fillMaxWidth()
                .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else Color.Transparent)
                .clickable(onClick = onClick)
                .clearAndSetSemantics { contentDescription = description },
    ) {
        Row(modifier = Modifier.fillMaxWidth().height(ROW_HEIGHT), verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = formatters.dayMonth(day.date),
                modifier = Modifier.width(DATE_WIDTH),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Canvas(modifier = Modifier.weight(1f).height(ROW_HEIGHT)) {
                drawTrack(colors)
                when (row.mode) {
                    ChartMode.SLEEP -> drawSleep(day, colors)
                    ChartMode.BOTTLES -> drawBottles(day, row.largestBottle, colors)
                    ChartMode.DIAPERS -> drawDiapers(day, colors)
                }
            }
            Text(
                text = totalText(resources, formatters, row.mode, day),
                modifier = Modifier.width(TOTAL_WIDTH),
                style = MaterialTheme.typography.labelMedium,
                textAlign = TextAlign.End,
            )
        }
        if (selected) {
            Text(
                text = detail,
                modifier = Modifier.padding(start = DATE_WIDTH, bottom = 6.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        }
    }
}

/** Hours in tenths, rounded half up: 13 h 50 min is 138. */
private fun hoursX10(seconds: Int): Int = (seconds * TENTHS + SECONDS_PER_HOUR / 2) / SECONDS_PER_HOUR

// A row: a strip for the bottle dots on top, the 24-hour track, and a gap below it that keeps
// each row's marks closer to its own track than to the row above.
private val DrawScope.dotStrip: Float get() = (BOTTLE_DOT * 2 + BAR_GAP).toPx()
private val DrawScope.barHeight: Float get() = size.height - dotStrip - ROW_GAP.toPx()

private fun DrawScope.x(second: Int): Float = size.width * second / DAY_S

private fun DrawScope.drawTrack(colors: ChartColors) {
    drawRect(colors.track, Offset(0f, dotStrip), Size(size.width, barHeight))
    for (hour in HOURS_PER_TICK until HOURS_PER_DAY step HOURS_PER_TICK) {
        val at = x(hour * SECONDS_PER_HOUR)
        drawLine(colors.grid, Offset(at, dotStrip), Offset(at, dotStrip + barHeight), strokeWidth = 1.dp.toPx())
    }
}

/** Time awake and sleep on the track; bottles as dots above it. */
private fun DrawScope.drawSleep(
    day: ChartDay,
    colors: ChartColors,
) {
    fun bar(
        span: ChartSpan,
        color: Color,
    ) {
        val left = x(span.fromS)
        // A very short span still shows as a hairline.
        val width = (x(span.toS) - left).coerceAtLeast(1.dp.toPx())
        drawRect(color, Offset(left, dotStrip), Size(width, barHeight))
    }
    day.awake.forEach { bar(it, colors.awake) }
    day.sleep.forEach { bar(it, colors.sleep) }
    val radius = BOTTLE_DOT.toPx()
    day.bottles.forEach {
        drawCircle(colors.bottle, radius, Offset(x(it.second).coerceIn(radius, size.width - radius), radius))
    }
}

/** Each bottle as a bar rising from the bottom of the track, as tall as its share of [largest]. */
private fun DrawScope.drawBottles(
    day: ChartDay,
    largest: Int,
    colors: ChartColors,
) {
    val width = BOTTLE_WIDTH.toPx()
    val bottom = dotStrip + barHeight
    day.bottles.forEach {
        val height = (barHeight * it.ml / largest).coerceAtLeast(2.dp.toPx())
        val left = x(it.second).coerceIn(0f, size.width - width)
        drawRect(colors.sleep, Offset(left, bottom - height), Size(width, height))
    }
}

/** Wet on the upper half of the track, dirty on the lower half; "both" shows both. */
private fun DrawScope.drawDiapers(
    day: ChartDay,
    colors: ChartColors,
) {
    val radius = DIAPER_DOT.toPx()
    // Wet marks sit on the middle of the upper half of the track, dirty ones on the lower half.
    val upper = dotStrip + barHeight * QUARTER
    val lower = dotStrip + barHeight * (1 - QUARTER)
    day.diapers.forEach {
        val at = x(it.second).coerceIn(radius, size.width - radius)
        if (it.wet) drawCircle(colors.wet, radius, Offset(at, upper))
        if (it.dirty) drawCircle(colors.dirty, radius, Offset(at, lower))
    }
}

private const val HOURS_PER_DAY = 24
private const val QUARTER = 0.25f
private val BOTTLE_DOT: Dp = 2.5.dp
private val DIAPER_DOT: Dp = 3.dp
private val BOTTLE_WIDTH: Dp = 3.dp
private val BAR_GAP: Dp = 2.dp
private val ROW_GAP: Dp = 8.dp

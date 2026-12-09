package eu.elraro.babytracker.ui.stats

import android.content.Context
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.Baby
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.GrowthMeasure
import eu.elraro.babytracker.domain.Sex
import eu.elraro.babytracker.stats.Feeding
import eu.elraro.babytracker.stats.StatsOutput
import eu.elraro.babytracker.surfaces.AppText
import eu.elraro.babytracker.ui.common.Formatters
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.Period

/** One line of the report. */
sealed interface ReportLine {
    data class Title(
        val text: String,
    ) : ReportLine

    data class Heading(
        val text: String,
    ) : ReportLine

    data class Row(
        val label: String,
        val value: String,
    ) : ReportLine

    data class Paragraph(
        val text: String,
    ) : ReportLine
}

/**
 * A summary to show the paediatrician: the period's averages from the statistics engine,
 * the measurements and their WHO percentiles, and the vaccines and milestones
 * recorded. Nothing is computed here. It names no one and
 * carries no notes, so it can be handed over or sent without exposing more than numbers.
 */
object PediatricianReport {
    private const val MAX_MEASUREMENTS = 12
    private const val MAX_NAMED = 40

    /** The lines of the report for what [state] shows (its range, statistics and growth). */
    fun content(
        context: Context,
        baby: Baby,
        state: StatsUiState,
        formatters: Formatters,
        now: Instant,
    ): List<ReportLine> {
        val stats = state.stats
        val text = Text(context)
        val lines = mutableListOf<ReportLine>(ReportLine.Title(text(R.string.report_title)))
        val today = now.atZone(formatters.zone).toLocalDate()
        val end = stats?.range?.end?.let(LocalDate::parse) ?: today
        stats?.range?.let { range ->
            lines +=
                ReportLine.Row(
                    text(R.string.report_period),
                    text(
                        R.string.report_period_value,
                        formatters.fullDate(LocalDate.parse(range.start)),
                        formatters.fullDate(end),
                    ),
                )
        }
        lines += ReportLine.Row(text(R.string.report_age), age(context, baby.dateOfBirth, end))
        baby.sex?.let {
            lines +=
                ReportLine.Row(
                    text(R.string.field_sex),
                    text(
                        if (it ==
                            Sex.FEMALE
                        ) {
                            R.string.sex_female
                        } else {
                            R.string.sex_male
                        },
                    ),
                )
        }
        if (stats != null) lines += averages(text, stats, formatters)
        lines += measurements(context, text, state.growth, state.percentiles, formatters)
        lines += named(text, R.string.report_vaccines, state.vaccines, formatters)
        lines += named(text, R.string.report_milestones, state.milestones, formatters)
        lines += ReportLine.Paragraph(text(R.string.report_footer, formatters.fullDate(today)))
        return lines
    }

    private fun averages(
        text: Text,
        stats: StatsOutput,
        formatters: Formatters,
    ): List<ReportLine> {
        val duration = { s: Int -> AppText.duration(text.context, Duration.ofSeconds(s.toLong())) }
        val ml = { v: Int -> text(R.string.amount_ml, v) }
        val tenths = { v: Int -> formatters.tenths(v) }
        val feeding = stats.feeding
        val sleep = stats.sleep
        // Breastfeeding only: no millilitre rows.
        val bottles = feeding.bottles > 0 || feeding.breastfeeds == 0
        return listOfNotNull(
            ReportLine.Heading(text(R.string.report_feeding)),
            text.row(R.string.report_ml_per_day, feeding.avgDailyMl.value, ml).takeIf { bottles },
            text.row(R.string.report_feeds_per_day, feeding.feedsPerDayX10.value, tenths),
            text.row(R.string.report_ml_per_bottle, feeding.amountMl.median, ml).takeIf { bottles },
            text.row(R.string.report_feed_interval, feeding.intervalS.median, duration),
        ) +
            breastRows(text, feeding, duration) +
            listOf(
                ReportLine.Heading(text(R.string.report_sleep)),
                text.row(R.string.report_sleep_per_day, sleep.avgTotalS.value, duration),
                text.row(R.string.report_night_sleep, sleep.avgNightS.value, duration),
                text.row(R.string.report_day_sleep, sleep.avgDayS.value, duration),
                text.row(R.string.report_naps_per_day, sleep.napsPerDayX10.value, tenths),
                text.row(R.string.report_nap_length, sleep.napDurationS.median, duration),
                text.row(R.string.report_wake_window, stats.wakeWindows.overall.median, duration),
                ReportLine.Heading(text(R.string.report_diapers)),
                text.row(R.string.report_diapers_per_day, stats.diapers.perDayX10.value, tenths),
                ReportLine.Row(
                    text(R.string.report_diapers_total),
                    text(
                        R.string.report_diapers_total_value,
                        stats.diapers.total.wet,
                        stats.diapers.total.dirty,
                        stats.diapers.total.both,
                    ),
                ),
                ReportLine.Paragraph(text(R.string.report_averages_note)),
            )
    }

    private fun measurements(
        context: Context,
        text: Text,
        growth: List<Event>,
        percentiles: Map<GrowthMeasure, Double>,
        formatters: Formatters,
    ): List<ReportLine> {
        if (growth.isEmpty()) return emptyList()
        val lines = mutableListOf<ReportLine>(ReportLine.Heading(text(R.string.report_growth)))
        growth.takeLast(MAX_MEASUREMENTS).asReversed().forEach { event ->
            val values =
                listOfNotNull(
                    event.weightG?.let { text(R.string.value_weight_kg, formatters.kilograms(it)) },
                    event.heightMm?.let { text(R.string.value_length_cm, formatters.centimetres(it)) },
                    event.headMm?.let { text(R.string.report_head_value, formatters.centimetres(it)) },
                )
            if (values.isNotEmpty()) {
                lines +=
                    ReportLine.Row(
                        formatters.fullDate(event.startedAt.atZone(formatters.zone).toLocalDate()),
                        values.joinToString(text(R.string.report_separator)),
                    )
            }
        }
        if (percentiles.isNotEmpty()) lines += ReportLine.Heading(text(R.string.report_percentiles))
        listOf(
            GrowthMeasure.WEIGHT to R.string.growth_weight,
            GrowthMeasure.LENGTH to R.string.growth_height,
            GrowthMeasure.HEAD to R.string.growth_head,
        ).forEach { (measure, label) ->
            percentiles[measure]?.let { lines += ReportLine.Row(text(label), percentileText(context, it)) }
        }
        if (percentiles.isNotEmpty()) lines += ReportLine.Paragraph(text(R.string.report_percentile_note))
        return lines
    }

    /** Vaccines or milestones by date, oldest first: the name only, never notes. */
    private fun named(
        text: Text,
        heading: Int,
        events: List<Event>,
        formatters: Formatters,
    ): List<ReportLine> {
        val rows =
            events.takeLast(MAX_NAMED).mapNotNull { event ->
                event.name?.let { name ->
                    ReportLine.Row(formatters.fullDate(event.startedAt.atZone(formatters.zone).toLocalDate()), name)
                }
            }
        return if (rows.isEmpty()) emptyList() else listOf(ReportLine.Heading(text(heading))) + rows
    }

    private fun age(
        context: Context,
        birth: LocalDate,
        on: LocalDate,
    ): String {
        val months =
            Period
                .between(birth, on)
                .toTotalMonths()
                .coerceAtLeast(0)
                .toInt()
        val days =
            Duration
                .between(
                    birth.plusMonths(months.toLong()).atStartOfDay(),
                    on.atStartOfDay(),
                ).toDays()
                .toInt()
        val res = context.resources
        return context.getString(
            R.string.report_age_value,
            res.getQuantityString(R.plurals.report_months, months, months),
            res.getQuantityString(R.plurals.report_days, days, days),
        )
    }

    /** Breastfeeding rows, only once a breastfeed is recorded in the period. */
    private fun breastRows(
        text: Text,
        feeding: Feeding,
        duration: (Int) -> String,
    ): List<ReportLine> =
        if (feeding.breastfeeds == 0) {
            emptyList()
        } else {
            listOf(
                text.row(R.string.report_breast_per_day, feeding.avgDailyBreastS.value, duration),
                text.row(R.string.report_breastfeed_length, feeding.breastfeedS.median, duration),
            )
        }

    /** Strings in the language on screen, and "not enough data" for a null value. */
    private class Text(
        val context: Context,
    ) {
        operator fun invoke(
            id: Int,
            vararg args: Any,
        ): String = context.getString(id, *args)

        fun row(
            label: Int,
            value: Int?,
            format: (Int) -> String,
        ) = ReportLine.Row(invoke(label), value?.let(format) ?: invoke(R.string.stats_not_enough))
    }
}

package eu.elraro.babytracker.domain

import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/** Sex as recorded for the WHO growth standards, which differ for girls and boys. */
enum class Sex(
    val wire: String,
) {
    FEMALE("female"),
    MALE("male"),
    ;

    companion object {
        fun of(wire: String?): Sex? = entries.firstOrNull { it.wire == wire }
    }
}

/** A measurement with a WHO standard, in the table's unit. */
enum class GrowthMeasure(
    val wire: String,
) {
    WEIGHT("weight_kg"),
    LENGTH("length_cm"),
    HEAD("head_cm"),
}

/**
 * The WHO Child Growth Standards as LMS parameters by age in days (asset
 * `who_growth_lms.csv`, tools/who-growth). Floating point, unlike the statistics engine:
 * this is a lookup in a published reference, not a statistic of the family's records
 * (docs/STATISTICS.md §10).
 */
class GrowthReference(
    private val tables: Map<Pair<GrowthMeasure, Sex>, List<Lms>>,
) {
    class Lms(
        val l: Double,
        val m: Double,
        val s: Double,
    )

    /**
     * The z-score of [value] at [ageDays], or null outside the tables (0–1856 days) or for a
     * non-positive value. Beyond ±3 it follows WHO's restricted application of the LMS
     * method: the distance between the 2 and 3 SD lines is used as the unit, so that the
     * skewed tail does not stretch extreme values.
     */
    fun zScore(
        measure: GrowthMeasure,
        sex: Sex,
        ageDays: Long,
        value: Double,
    ): Double? {
        val table = tables[measure to sex] ?: return null
        if (ageDays < 0 || ageDays >= table.size || value <= 0) return null
        val p = table[ageDays.toInt()]
        val z = if (p.l == 0.0) ln(value / p.m) / p.s else ((value / p.m).pow(p.l) - 1) / (p.l * p.s)
        return when {
            z > EXTREME -> EXTREME + (value - p.sd(EXTREME)) / (p.sd(EXTREME) - p.sd(EXTREME - 1))
            z < -EXTREME -> -EXTREME + (value - p.sd(-EXTREME)) / (p.sd(1 - EXTREME) - p.sd(-EXTREME))
            else -> z
        }
    }

    /** The last age in days the table for [measure] and [sex] covers, or null without one. */
    fun lastDay(
        measure: GrowthMeasure,
        sex: Sex,
    ): Int? = tables[measure to sex]?.lastIndex

    /** The value at z-score [z] for [ageDays] (a WHO line such as percentile 3 or 97), or null outside the tables. */
    fun valueAt(
        measure: GrowthMeasure,
        sex: Sex,
        ageDays: Int,
        z: Double,
    ): Double? = tables[measure to sex]?.getOrNull(ageDays)?.sd(z)

    private fun Lms.sd(k: Double): Double = if (l == 0.0) m * exp(s * k) else m * (1 + l * s * k).pow(1 / l)

    companion object {
        private const val EXTREME = 3.0
        private const val COLUMNS = 6

        /** Parses the asset: `measure,sex,day,l,m,s` rows in day order; `#` lines and the header are skipped. */
        fun parse(lines: Sequence<String>): GrowthReference {
            val tables = mutableMapOf<Pair<GrowthMeasure, Sex>, MutableList<Lms>>()
            for (line in lines) {
                val cells = line.split(',')
                if (line.startsWith("#") || cells.size != COLUMNS) continue
                val measure = GrowthMeasure.entries.firstOrNull { it.wire == cells[0] } ?: continue
                val sex = Sex.of(cells[1]) ?: continue
                val rows = tables.getOrPut(measure to sex) { mutableListOf() }
                val (day, lms) = cells.drop(2).let { it.first() to it.drop(1).map(String::toDouble) }
                check(day.toInt() == rows.size) { "growth table out of order" }
                val (l, m, sd) = lms
                rows += Lms(l, m, sd)
            }
            return GrowthReference(tables)
        }

        /** Share of the reference population below [z], in percent (normal distribution). */
        fun percentile(z: Double): Double = PERCENT * normalCdf(z)

        /** Φ(z) from the complementary error function (Numerical Recipes `erfcc`, error < 1.2e-7). */
        private fun normalCdf(z: Double): Double {
            val x = abs(z) / SQRT2
            val t = 1 / (1 + x / 2)
            val poly = ERFC.foldRight(0.0) { c, acc -> c + t * acc }
            val erfc = t * exp(-x * x + poly)
            return if (z >= 0) 1 - erfc / 2 else erfc / 2
        }

        private const val PERCENT = 100.0
        private const val SQRT2 = 1.4142135623730951
        private val ERFC =
            doubleArrayOf(
                -1.26551223,
                1.00002368,
                0.37409196,
                0.09678418,
                -0.18628806,
                0.27886807,
                -1.13520398,
                1.48851587,
                -0.82215223,
                0.17087277,
            ).toList()
    }
}

/** Where the latest measurement of each kind falls in the WHO standard for the baby's age and sex. */
object GrowthPercentiles {
    private const val GRAMS_PER_KG = 1000.0
    private const val MM_PER_CM = 10.0

    /** Percent of the reference population below each latest measurement; empty without [Baby.sex]. */
    fun latest(
        reference: GrowthReference,
        baby: Baby,
        measurements: List<Event>,
    ): Map<GrowthMeasure, Double> {
        val sex = baby.sex ?: return emptyMap()
        return GrowthMeasure.entries
            .mapNotNull { measure ->
                val event = measurements.lastOrNull { value(measure, it) != null } ?: return@mapNotNull null
                val zone = runCatching { ZoneId.of(event.timezone) }.getOrNull() ?: return@mapNotNull null
                val age =
                    ChronoUnit.DAYS.between(baby.dateOfBirth, event.startedAt.atZone(zone).toLocalDate())
                val z = reference.zScore(measure, sex, age, value(measure, event) ?: 0.0) ?: return@mapNotNull null
                measure to GrowthReference.percentile(z)
            }.toMap()
    }

    /** The measurement of [measure] in [event], in the table's unit (kg or cm), or null. */
    internal fun value(
        measure: GrowthMeasure,
        event: Event,
    ): Double? =
        when (measure) {
            GrowthMeasure.WEIGHT -> event.weightG?.div(GRAMS_PER_KG)
            GrowthMeasure.LENGTH -> event.heightMm?.div(MM_PER_CM)
            GrowthMeasure.HEAD -> event.headMm?.div(MM_PER_CM)
        }
}

/** What the growth-curve chart draws for one measurement kind. */
class GrowthCurve(
    val measure: GrowthMeasure,
    /** Ages, in days from birth, at which [lines] are sampled; from 0, ascending. */
    val ages: List<Int>,
    /** The WHO lines by percentile (3, 15, 50, 85, 97), one value per age, in the table's unit. */
    val lines: Map<Int, List<Double>>,
    /** The baby's measurements as (age in days, value), oldest first; only ages inside [ages]. */
    val points: List<Pair<Int, Double>>,
) {
    val lowest: Double get() = (lines.values.flatten() + points.map { it.second }).min()
    val highest: Double get() = (lines.values.flatten() + points.map { it.second }).max()
}

/** The WHO curves around the baby's measurements (docs/STATISTICS.md §10). */
object GrowthCurves {
    /** Percentiles drawn, with their z-scores (Φ⁻¹(p/100), WHO's chart lines). */
    val PERCENTILES = linkedMapOf(3 to -1.880794, 15 to -1.036433, 50 to 0.0, 85 to 1.036433, 97 to 1.880794)

    private const val MIN_SPAN_DAYS = 91
    private const val MARGIN_DAYS = 30
    private const val SAMPLES = 60

    /**
     * The chart of [measure] for [baby], or null without [Baby.sex] or without a
     * measurement of that kind inside the tables. It starts at birth and ends a month after
     * the latest measurement, at least three months, at most the end of the tables.
     */
    fun of(
        reference: GrowthReference,
        baby: Baby,
        measurements: List<Event>,
        measure: GrowthMeasure,
    ): GrowthCurve? {
        val sex = baby.sex ?: return null
        val last = reference.lastDay(measure, sex) ?: return null
        val points =
            measurements.mapNotNull { event ->
                val value = GrowthPercentiles.value(measure, event) ?: return@mapNotNull null
                val zone = runCatching { ZoneId.of(event.timezone) }.getOrNull() ?: return@mapNotNull null
                val age = ChronoUnit.DAYS.between(baby.dateOfBirth, event.startedAt.atZone(zone).toLocalDate())
                if (age in 0..last) age.toInt() to value else null
            }
        if (points.isEmpty()) return null
        val span = (points.maxOf { it.first } + MARGIN_DAYS).coerceIn(MIN_SPAN_DAYS, last)
        val step = maxOf(1, span / SAMPLES)
        val ages = ((0..span step step).toList() + span).distinct()
        val lines =
            PERCENTILES.mapValues { (_, z) ->
                ages.map { requireNotNull(reference.valueAt(measure, sex, it, z)) }
            }
        return GrowthCurve(measure, ages, lines, points)
    }
}

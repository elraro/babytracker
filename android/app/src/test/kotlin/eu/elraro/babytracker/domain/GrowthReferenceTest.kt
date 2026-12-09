package eu.elraro.babytracker.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate

/** Checked against the SD lines WHO publishes next to the LMS values in the same tables. */
class GrowthReferenceTest {
    private val reference: GrowthReference =
        File("src/main/assets/who_growth_lms.csv").useLines {
            GrowthReference.parse(it)
        }

    private fun z(
        measure: GrowthMeasure,
        sex: Sex,
        day: Long,
        value: Double,
    ) = requireNotNull(reference.zScore(measure, sex, day, value))

    @Test
    fun `the published SD lines come out at whole z-scores, including the restricted tails`() {
        // Weight, boys, birth: SD4neg … SD4 = 1.701, 2.080, 2.459, 2.881, 3.346, 3.859, 4.419, 5.031, 5.642 kg.
        val boysAtBirth = listOf(1.701, 2.080, 2.459, 2.881, 3.346, 3.859, 4.419, 5.031, 5.642)
        boysAtBirth.forEachIndexed {
            i,
            kg,
            ->
            assertEquals("SD${i - 4}", i - 4.0, z(GrowthMeasure.WEIGHT, Sex.MALE, 0, kg), 0.01)
        }
        // Weight, girls, one year (L < 0): SD3neg 6.273, SD2 11.506, SD4 14.721 kg.
        assertEquals(-3.0, z(GrowthMeasure.WEIGHT, Sex.FEMALE, 365, 6.273), 0.01)
        assertEquals(2.0, z(GrowthMeasure.WEIGHT, Sex.FEMALE, 365, 11.506), 0.01)
        assertEquals(4.0, z(GrowthMeasure.WEIGHT, Sex.FEMALE, 365, 14.721), 0.01)
        // Length, girls, two years: SD1neg 83.175 cm. Head, boys, day 100: SD2 43.226 cm.
        assertEquals(-1.0, z(GrowthMeasure.LENGTH, Sex.FEMALE, 730, 83.175), 0.01)
        assertEquals(2.0, z(GrowthMeasure.HEAD, Sex.MALE, 100, 43.226), 0.01)
        // The last day of the tables, and the one after it.
        assertEquals(0.0, z(GrowthMeasure.WEIGHT, Sex.FEMALE, 1856, 18.389), 0.01)
        assertNull(reference.zScore(GrowthMeasure.WEIGHT, Sex.FEMALE, 1857, 18.0))
        assertNull(reference.zScore(GrowthMeasure.WEIGHT, Sex.FEMALE, -1, 3.0))
    }

    @Test
    fun `percentiles follow the normal distribution`() {
        assertEquals(50.0, GrowthReference.percentile(0.0), 1e-4)
        assertEquals(84.134, GrowthReference.percentile(1.0), 0.001)
        assertEquals(2.275, GrowthReference.percentile(-2.0), 0.001)
        assertEquals(99.865, GrowthReference.percentile(3.0), 0.001)
    }

    @Test
    fun `the latest measurement of each kind is placed at the baby's age that day, only with a sex`() {
        val baby = Baby("b", "Vera", LocalDate.of(2026, 1, 1), sex = Sex.FEMALE)

        fun measurement(
            day: String,
            weightG: Int? = null,
            headMm: Int? = null,
        ) = Event(
            day,
            "b",
            EventType.MEASUREMENT,
            Instant.parse("${day}T10:00:00Z"),
            timezone = "Europe/Madrid",
            weightG = weightG,
            headMm = headMm,
        )
        // 1 January 2027 is day 365: the girls' median weight is 8.946 kg.
        val events = listOf(measurement("2026-07-01", weightG = 7000), measurement("2027-01-01", weightG = 8946))
        val percentiles = GrowthPercentiles.latest(reference, baby, events)
        assertEquals(setOf(GrowthMeasure.WEIGHT), percentiles.keys)
        assertEquals(50.0, percentiles.getValue(GrowthMeasure.WEIGHT), 0.1)
        assertEquals(
            emptyMap<GrowthMeasure, Double>(),
            GrowthPercentiles.latest(reference, baby.copy(sex = null), events),
        )
    }

    @Test
    fun `the curves run from birth past the latest measurement through WHO's own lines`() {
        val baby = Baby("b", "Vera", LocalDate.of(2026, 1, 1), sex = Sex.FEMALE)

        fun weighing(
            day: String,
            grams: Int,
        ) = Event(
            day,
            "b",
            EventType.MEASUREMENT,
            Instant.parse("${day}T10:00:00Z"),
            timezone = "Europe/Madrid",
            weightG = grams,
        )
        val events = listOf(weighing("2026-01-01", 3300), weighing("2026-05-01", 6200), weighing("2027-01-01", 8946))
        val curve = requireNotNull(GrowthCurves.of(reference, baby, events, GrowthMeasure.WEIGHT))
        // Ages 0, 120 and 365 days; the chart ends a month after the last one.
        assertEquals(listOf(0, 120, 365), curve.points.map { it.first })
        assertEquals(0, curve.ages.first())
        assertEquals(395, curve.ages.last())
        assertEquals(listOf(3, 15, 50, 85, 97), curve.lines.keys.toList())
        // The median line at one year is the girls' median weight, 8.946 kg; P3 is below P97 everywhere.
        val at365 = curve.ages.indexOf(365).takeIf { it >= 0 }
        at365?.let { assertEquals(8.946, curve.lines.getValue(50)[it], 0.001) }
        assertEquals(8.946, requireNotNull(reference.valueAt(GrowthMeasure.WEIGHT, Sex.FEMALE, 365, 0.0)), 0.001)
        curve.ages.indices.forEach { i -> assert(curve.lines.getValue(3)[i] < curve.lines.getValue(97)[i]) }
        // P3 and P97 are WHO's lines at z = ∓1.881.
        assertEquals(3.0, GrowthReference.percentile(GrowthCurves.PERCENTILES.getValue(3)), 0.01)
        assertEquals(97.0, GrowthReference.percentile(GrowthCurves.PERCENTILES.getValue(97)), 0.01)
        // A young baby's chart still spans three months; no sex or no measurement of that kind, no chart.
        val young = requireNotNull(GrowthCurves.of(reference, baby, events.take(1), GrowthMeasure.WEIGHT))
        assertEquals(91, young.ages.last())
        assertNull(GrowthCurves.of(reference, baby.copy(sex = null), events, GrowthMeasure.WEIGHT))
        assertNull(GrowthCurves.of(reference, baby, events, GrowthMeasure.HEAD))
    }
}

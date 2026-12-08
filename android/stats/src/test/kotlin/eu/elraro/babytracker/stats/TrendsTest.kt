package eu.elraro.babytracker.stats

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** The same hand-worked case as the Go engine's TestTrendsByHand. */
class TrendsTest {
    private val zone = ZoneId.of("Europe/Madrid")

    private fun input(days: Int): StatsInput =
        StatsInput(
            timezone = zone.id,
            end = "2026-10-16",
            days = days,
            now = LocalDateTime.of(2026, 10, 16, 12, 0).atZone(zone).toInstant(),
            // One bottle a day at 09:00, 100 ml rising by 10 ml; none on 8 October.
            events =
                (0 until 16).filter { it != 7 }.map { d ->
                    StatEvent(
                        id = "b${'a' + d}",
                        type = "bottle",
                        startedAt = LocalDateTime.of(2026, 10, 1 + d, 9, 0).atZone(zone).toInstant(),
                        endedAt = null,
                        timezone = zone.id,
                        amountMl = 100 + 10 * d,
                        diaperKind = null,
                        sleepKind = null,
                    )
                },
        )

    @Test
    fun `a steadily rising intake is a trend up, a constant count and missing sleep are not`() {
        val trends = Stats.compute(input(16)).patterns.trends
        assertEquals(7, trends.halfDays)
        val byName = trends.metrics.associateBy { it.metric }

        val intake = byName.getValue("daily_intake_ml")
        assertEquals(
            listOf(130, 210, 1000, 14),
            listOf(intake.first, intake.second, intake.spearmanX1000, intake.sampleSize),
        )
        assertEquals(Trend.UP, intake.direction)

        val feeds = byName.getValue("feeds_per_day")
        assertNull(feeds.spearmanX1000)
        assertEquals(Trend.NONE, feeds.direction)

        val sleep = byName.getValue("daily_sleep_s")
        assertEquals(0, sleep.sampleSize)
        assertNull(sleep.first)
    }

    @Test
    fun `ranges under 14 days have no trends`() {
        assertEquals(Trends(0, emptyList()), Stats.compute(input(13)).patterns.trends)
    }
}

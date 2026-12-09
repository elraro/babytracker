package eu.elraro.babytracker.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.Baby
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.GrowthMeasure
import eu.elraro.babytracker.domain.Sex
import eu.elraro.babytracker.stats.StatEvent
import eu.elraro.babytracker.stats.Stats
import eu.elraro.babytracker.stats.StatsInput
import eu.elraro.babytracker.ui.common.Formatters
import eu.elraro.babytracker.ui.stats.PediatricianReport
import eu.elraro.babytracker.ui.stats.ReportLine
import eu.elraro.babytracker.ui.stats.ReportPdf
import eu.elraro.babytracker.ui.stats.StatsUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
class PediatricianReportTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val zone = ZoneId.of("Europe/Madrid")
    private val now = Instant.parse("2026-10-08T10:00:00Z")
    private val formatters = Formatters(Locale.UK, true, zone)
    private val baby = Baby("b", "Vera", LocalDate.of(2026, 7, 1), notes = "Allergic to nothing", sex = Sex.FEMALE)

    private val vaccine =
        Event(
            "v",
            "b",
            EventType.VACCINE,
            Instant.parse("2026-09-01T09:00:00Z"),
            timezone = zone.id,
            name = "Hexavalent",
            notes = "Slight fever afterwards",
        )
    private val milestone =
        Event(
            "h",
            "b",
            EventType.MILESTONE,
            Instant.parse("2026-09-20T09:00:00Z"),
            timezone = zone.id,
            name = "First smile",
        )

    private fun state(): StatsUiState {
        // A bottle of 150 ml at 08:00 and 12:00 local on each of the seven days.
        val bottles =
            (1..7).flatMap { day ->
                listOf(8, 12).map { hour ->
                    StatEvent(
                        id = "f$day$hour",
                        type = "bottle",
                        startedAt =
                            LocalDate
                                .of(2026, 10, day)
                                .atTime(hour, 0)
                                .atZone(zone)
                                .toInstant(),
                        timezone = zone.id,
                        amountMl = 150,
                    )
                }
            }
        val stats = Stats.compute(StatsInput(zone.id, "2026-10-08", 7, now, bottles))
        val weighing =
            Event(
                "m",
                "b",
                EventType.MEASUREMENT,
                Instant.parse("2026-10-01T09:00:00Z"),
                timezone = zone.id,
                weightG = 5900,
                notes = "Weighed at the clinic",
            )
        return StatsUiState(
            loading = false,
            days = 7,
            stats = stats,
            babyId = "b",
            growth = listOf(weighing),
            percentiles = mapOf(GrowthMeasure.WEIGHT to 45.2),
            baby = baby,
            vaccines = listOf(vaccine),
            milestones = listOf(milestone),
        )
    }

    @Test
    fun `the report has the period's figures and measurements, and no name or notes`() {
        val lines = PediatricianReport.content(context, baby, state(), formatters, now)
        val text = lines.joinToString("\n") { it.toString() }
        assertFalse(text.contains("Vera"))
        assertFalse(text.contains("Allergic"))
        assertFalse(text.contains("clinic"))

        fun row(label: Int) =
            lines.filterIsInstance<ReportLine.Row>().single { it.label == context.getString(label) }.value
        // Seven complete days of 300 ml in two bottles; 8 October is still in progress.
        assertEquals("300 ml", row(R.string.report_ml_per_day))
        assertEquals("2.0", row(R.string.report_feeds_per_day))
        assertEquals("150 ml", row(R.string.report_ml_per_bottle))
        // No breastfeed in the period: no breastfeeding rows.
        assertFalse(lines.any { it is ReportLine.Row && it.label == context.getString(R.string.report_breast_per_day) })
        // No sleep was recorded: a gap, never a zero.
        assertEquals(context.getString(R.string.stats_not_enough), row(R.string.report_sleep_per_day))
        assertEquals("3 months, 7 days", row(R.string.report_age))
        assertEquals(context.getString(R.string.growth_percentile, 45), row(R.string.growth_weight))
        assertTrue(lines.any { it is ReportLine.Row && it.value == "5.9 kg" })
        // Vaccines and milestones by date, without their notes.
        val headings = lines.filterIsInstance<ReportLine.Heading>().map { it.text }
        assertTrue(context.getString(R.string.report_vaccines) in headings)
        assertTrue(context.getString(R.string.report_milestones) in headings)
        assertTrue(lines.any { it is ReportLine.Row && it.value == "Hexavalent" })
        assertTrue(lines.any { it is ReportLine.Row && it.value == "First smile" })
        assertFalse(text.contains("fever"))
    }

    @Test
    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    fun `the lines are laid out on A4 pages`() {
        val pages = mutableListOf<Bitmap>()
        var finished = 0
        val sink =
            object : ReportPdf.Pages {
                override fun start(
                    number: Int,
                    width: Int,
                    height: Int,
                ): Canvas {
                    assertEquals(pages.size + 1, number)
                    return Canvas(Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also(pages::add))
                }

                override fun finish() {
                    finished++
                }
            }
        ReportPdf.draw(context, PediatricianReport.content(context, baby, state(), formatters, now), sink)
        // With the vaccines and milestones it runs onto a second page; every page is finished.
        assertEquals(2, pages.size)
        assertEquals(pages.size, finished)
        assertTrue(pages.all { it.width == 595 })
        // Something was drawn on the last page too: not every pixel is still transparent.
        val page = pages.last()
        assertTrue(
            (0 until page.height step 4).any { y ->
                (0 until page.width step 4).any { x ->
                    page.getPixel(x, y) !=
                        0
                }
            },
        )
        System.getProperty("report.png")?.let { path ->
            java.io
                .File(path)
                .outputStream()
                .use { page.compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
    }
}

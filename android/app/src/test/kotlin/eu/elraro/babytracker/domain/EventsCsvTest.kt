package eu.elraro.babytracker.domain

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class EventsCsvTest {
    private val madrid = ZoneId.of("Europe/Madrid")
    private val birth = LocalDate.of(2026, 7, 4)

    private fun event(
        id: String,
        type: EventType,
        start: String,
        end: String? = null,
        zone: String = "Europe/Madrid",
    ) = Event(
        id = id,
        babyId = "b",
        type = type,
        startedAt = Instant.parse(start),
        endedAt = end?.let(Instant::parse),
        timezone = zone,
    )

    private fun lines(csv: String) = csv.removeSuffix("\r\n").split("\r\n")

    @Test
    fun `the first columns are those of the server export, then everything else`() {
        val csv = EventsCsv.write(emptyList(), birth, madrid)
        assertEquals(
            "type,sleep_kind,amount_ml,start_local,end_local,timezone,day_of_life," +
                "started_at,ended_at,milk_kind,diaper_kind,weight_g,height_mm,head_mm," +
                "breast_side,temperature_c10,name,dose,notes",
            lines(csv).single(),
        )
    }

    @Test
    fun `rows are in start order with local times in the zone of the event`() {
        val sleep =
            event("2", EventType.SLEEP, "2026-07-05T21:30:00Z", "2026-07-06T05:15:30.500Z")
                .copy(sleepKind = SleepKind.NIGHT)
        val bottle =
            event("1", EventType.BOTTLE, "2026-07-05T16:00:00Z", zone = "America/New_York")
                .copy(amountMl = 120, milkKind = MilkKind.FORMULA)
        val rows = lines(EventsCsv.write(listOf(sleep, bottle), birth, madrid)).drop(1)
        assertEquals(
            listOf(
                "bottle,,120,2026-07-05 12:00:00,,America/New_York,1,2026-07-05T16:00:00Z,,formula,,,,,,,,,",
                "sleep,night,,2026-07-05 23:30:00,2026-07-06 07:15:30,Europe/Madrid,1," +
                    "2026-07-05T21:30:00Z,2026-07-06T05:15:30Z,,,,,,,,,,",
            ),
            rows,
        )
    }

    @Test
    fun `notes are quoted when needed and never read as a formula`() {
        val note =
            event("1", EventType.NOTE, "2026-07-10T10:00:00Z")
                .copy(notes = "=HYPERLINK(\"x\"), then\nmore")
        val row = lines(EventsCsv.write(listOf(note), birth, madrid))[1]
        assertEquals(
            "note,,,2026-07-10 12:00:00,,Europe/Madrid,6,2026-07-10T10:00:00Z,,,,,,,,,,," +
                "\"'=HYPERLINK(\"\"x\"\"), then\nmore\"",
            // Rows end in CRLF, so the LF inside the quoted note stays in its row.
            row,
        )
    }

    @Test
    fun `the later types have their own columns, and names are defused like notes`() {
        val medicine =
            event("1", EventType.MEDICATION, "2026-07-10T10:00:00Z")
                .copy(name = "+Vitamin D", dose = "2 drops")
        val feed =
            event("2", EventType.BREASTFEED, "2026-07-10T11:00:00Z")
                .copy(breastSide = BreastSide.LEFT)
        val rows = lines(EventsCsv.write(listOf(medicine, feed), birth, madrid)).drop(1)
        assertEquals(
            listOf(
                "medication,,,2026-07-10 12:00:00,,Europe/Madrid,6,2026-07-10T10:00:00Z,,,,,,,,,'+Vitamin D,2 drops,",
                "breastfeed,,,2026-07-10 13:00:00,,Europe/Madrid,6,2026-07-10T11:00:00Z,,,,,,,left,,,,",
            ),
            rows,
        )
    }

    @Test
    fun `an unknown zone falls back to the given one`() {
        val diaper =
            event("1", EventType.DIAPER, "2026-07-10T10:00:00Z", zone = "Mars/Base")
                .copy(diaperKind = DiaperKind.BOTH)
        val row = lines(EventsCsv.write(listOf(diaper), birth, madrid))[1]
        assertEquals("diaper,,,2026-07-10 12:00:00,,Mars/Base,6,2026-07-10T10:00:00Z,,,both,,,,,,,,", row)
    }
}

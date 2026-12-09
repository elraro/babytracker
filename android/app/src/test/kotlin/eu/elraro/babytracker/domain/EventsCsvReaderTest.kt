package eu.elraro.babytracker.domain

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

class EventsCsvReaderTest {
    private val madrid = "Europe/Madrid"

    private fun event(
        id: String,
        type: EventType,
        start: String,
        end: String? = null,
        zone: String = madrid,
    ) = Event(id, "b", type, Instant.parse(start), end?.let(Instant::parse), zone)

    private val events =
        listOf(
            event("1", EventType.BOTTLE, "2026-10-08T06:00:00Z").copy(amountMl = 120, milkKind = MilkKind.FORMULA),
            // Across midnight and recorded in another zone.
            event("2", EventType.SLEEP, "2026-10-08T21:30:00Z", "2026-10-09T04:15:00Z", "America/New_York")
                .copy(sleepKind = SleepKind.NIGHT, notes = "woke once, then \"slept\"\nwell"),
            // The night clocks went back in Madrid.
            event("3", EventType.DIAPER, "2026-10-25T01:30:00Z").copy(diaperKind = DiaperKind.BOTH),
            event(
                "4",
                EventType.MEASUREMENT,
                "2026-10-10T09:00:00Z",
            ).copy(weightG = 5400, heightMm = 590, headMm = 395),
            event(
                "5",
                EventType.BREASTFEED,
                "2026-10-08T08:00:00Z",
                "2026-10-08T08:12:00Z",
            ).copy(breastSide = BreastSide.LEFT),
            event("6", EventType.TEMPERATURE, "2026-10-08T10:00:00Z").copy(temperatureC10 = 372),
            // Text a spreadsheet would run as a formula is written with a leading quote and read back as typed.
            event("7", EventType.MEDICATION, "2026-10-08T11:00:00Z").copy(name = "=Paracetamol, 2", dose = "-1 ml"),
            event("8", EventType.FOOD, "2026-10-08T12:00:00Z").copy(name = "'pear"),
        )

    private fun withoutIds(list: List<Event>) = list.map { it.copy(id = "", babyId = "") }

    @Test
    fun `an export is read back exactly, in start order`() {
        val csv = EventsCsv.write(events, LocalDate.of(2026, 8, 1), ZoneId.of(madrid))
        val read = EventsCsvReader.read(csv)
        assertEquals(0, read.unreadable)
        assertEquals(withoutIds(events.sortedBy { it.startedAt }), read.events)
    }

    @Test
    fun `columns are found by name, and unknown columns are ignored`() {
        val csv = "extra,started_at,type,timezone,amount_ml\nx,2026-10-08T06:00:00Z,bottle,Europe/Madrid,90\n"
        val read = EventsCsvReader.read(csv)
        assertEquals(listOf(90), read.events.map { it.amountMl })
    }

    @Test
    fun `rows that cannot be read are counted, not guessed`() {
        val csv =
            listOf(
                "type,started_at,ended_at,timezone,amount_ml,diaper_kind",
                "bottle,2026-10-08T06:00:00Z,,Europe/Madrid,90,",
                "rocket,2026-10-08T06:00:00Z,,Europe/Madrid,,",
                "bottle,yesterday,,Europe/Madrid,90,",
                "bottle,2026-10-08T07:00:00Z,,Mars/Olympus,90,",
                "bottle,2026-10-08T08:00:00Z,,Europe/Madrid,ninety,",
                "diaper,2026-10-08T09:00:00Z,,Europe/Madrid,,soaked",
                "sleep,2026-10-08T09:00:00Z,later,Europe/Madrid,,",
                ",,,,,",
            ).joinToString("\r\n")
        val read = EventsCsvReader.read(csv)
        assertEquals(1, read.events.size)
        assertEquals(6, read.unreadable)
    }

    @Test
    fun `a file that is not an export gives nothing`() {
        listOf("", "\uFEFF", "name,age\nAna,3\n", "not a csv at all", "\"unterminated").forEach {
            val read = EventsCsvReader.read(it)
            assertTrue(it, read.events.isEmpty() && read.unreadable == 0)
        }
    }

    @Test
    fun `a byte-order mark and LF line ends are accepted`() {
        val csv = "\uFEFFtype,started_at,timezone\nbottle,2026-10-08T06:00:00Z,Europe/Madrid\n"
        assertEquals(1, EventsCsvReader.read(csv).events.size)
    }
}

package eu.elraro.babytracker.domain

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/**
 * Every record of a baby as CSV (RFC 4180), for the parents to keep or to open in a
 * spreadsheet. The first seven columns are those of `tools/sleep-chart/export.sh`, so the
 * chart script reads an export made on the phone as well.
 *
 * Local times use the zone the event was recorded in, as on the server. Instants are also
 * given in UTC, so no information is lost.
 */
object EventsCsv {
    val COLUMNS =
        listOf(
            "type",
            "sleep_kind",
            "amount_ml",
            "start_local",
            "end_local",
            "timezone",
            "day_of_life",
            "started_at",
            "ended_at",
            "milk_kind",
            "diaper_kind",
            "weight_g",
            "height_mm",
            "head_mm",
            "breast_side",
            "temperature_c10",
            "name",
            "dose",
            "notes",
        )

    // The format PostgreSQL prints a timestamp in, which the chart script parses.
    private val LOCAL: DateTimeFormatter = DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm:ss")

    // A cell starting with one of these is run as a formula by spreadsheets.
    private val FORMULA_START = setOf('=', '+', '-', '@', '\t', '\r')
    private val NEEDS_QUOTES = setOf(',', '"', '\n', '\r')

    /** [events] in any order; the CSV lists them by start time. */
    fun write(
        events: List<Event>,
        dateOfBirth: LocalDate,
        fallbackZone: ZoneId,
    ): String {
        val out = StringBuilder()
        out.appendRow(COLUMNS)
        events.sortedWith(compareBy({ it.startedAt }, { it.id })).forEach { event ->
            val zone = zoneOf(event.timezone, fallbackZone)
            val start = event.startedAt.atZone(zone)
            out.appendRow(
                listOf(
                    event.type.wire,
                    event.sleepKind?.wire,
                    event.amountMl?.toString(),
                    LOCAL.format(start.truncatedTo(ChronoUnit.SECONDS)),
                    event.endedAt?.let { LOCAL.format(it.atZone(zone).truncatedTo(ChronoUnit.SECONDS)) },
                    event.timezone,
                    ChronoUnit.DAYS.between(dateOfBirth, start.toLocalDate()).toString(),
                    utc(event.startedAt),
                    event.endedAt?.let(::utc),
                    event.milkKind?.wire,
                    event.diaperKind?.wire,
                    event.weightG?.toString(),
                    event.heightMm?.toString(),
                    event.headMm?.toString(),
                    event.breastSide?.wire,
                    event.temperatureC10?.toString(),
                    event.name?.let(::defuse),
                    event.dose?.let(::defuse),
                    event.notes?.let(::defuse),
                ),
            )
        }
        return out.toString()
    }

    private fun utc(instant: Instant) = instant.truncatedTo(ChronoUnit.SECONDS).toString()

    private fun zoneOf(
        id: String,
        fallback: ZoneId,
    ): ZoneId =
        try {
            ZoneId.of(id)
        } catch (_: DateTimeException) {
            fallback
        }

    /** Free text that a spreadsheet would take for a formula is kept as text. */
    private fun defuse(text: String): String = if (text.firstOrNull() in FORMULA_START) "'$text" else text

    private fun StringBuilder.appendRow(cells: List<String?>) {
        cells.forEachIndexed { index, cell ->
            if (index > 0) append(',')
            append(quote(cell.orEmpty()))
        }
        append("\r\n")
    }

    private fun quote(cell: String): String =
        if (cell.any { it in NEEDS_QUOTES }) {
            "\"" + cell.replace("\"", "\"\"") + "\""
        } else {
            cell
        }
}

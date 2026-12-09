package eu.elraro.babytracker.domain

import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** What [EventsCsvReader.read] found: the readable rows, and how many rows it could not read. */
class CsvImport(
    /** Events without an ID or baby yet ([Event.id] and [Event.babyId] are empty). */
    val events: List<Event>,
    val unreadable: Int,
)

/**
 * Reads a file written by [EventsCsv] (this app's export), by header name, so columns may be
 * in any order and unknown columns are ignored. Instants come from `started_at`/`ended_at`
 * (UTC); the local-time columns are only for people. Throws nothing: a file that is not an
 * export gives no events.
 */
object EventsCsvReader {
    /** The export adds this before free text that a spreadsheet would run as a formula. */
    private const val DEFUSE = '\''

    /** Some editors save UTF-8 with this mark at the start. */
    private const val BYTE_ORDER_MARK = "\uFEFF"
    private val FORMULA_START = setOf('=', '+', '-', '@', '\t', '\r')

    fun read(text: String): CsvImport {
        val rows = parse(text.removePrefix(BYTE_ORDER_MARK))
        val header = rows.firstOrNull()?.map { it.trim() } ?: return CsvImport(emptyList(), 0)
        if ("type" !in header || "started_at" !in header) return CsvImport(emptyList(), 0)
        val index = header.withIndex().associate { (i, name) -> name to i }
        var unreadable = 0
        val events =
            rows.drop(1).filter { row -> row.any { it.isNotBlank() } }.mapNotNull { row ->
                val cell = { name: String -> index[name]?.let(row::getOrNull)?.takeIf { it.isNotEmpty() } }
                event(cell).also { if (it == null) unreadable++ }
            }
        return CsvImport(events, unreadable)
    }

    private fun event(cell: (String) -> String?): Event? {
        val type = cell("type")?.let(EventType::fromWire) ?: return null
        val start = cell("started_at")?.let(::instant) ?: return null
        val zone = cell("timezone")?.takeIf(::validZone) ?: return null
        // A cell that is present but cannot be read spoils the row; an empty cell is just absent.
        var spoiled = false

        fun <T : Any> read(
            name: String,
            parse: (String) -> T?,
        ): T? = cell(name)?.let { parse(it) ?: null.also { spoiled = true } }
        val event =
            Event(
                id = "",
                babyId = "",
                type = type,
                startedAt = start,
                endedAt = read("ended_at", ::instant),
                timezone = zone,
                amountMl = read("amount_ml", String::toIntOrNull),
                milkKind = read("milk_kind", MilkKind::fromWire),
                diaperKind = read("diaper_kind", DiaperKind::fromWire),
                sleepKind = read("sleep_kind", SleepKind::fromWire),
                weightG = read("weight_g", String::toIntOrNull),
                heightMm = read("height_mm", String::toIntOrNull),
                headMm = read("head_mm", String::toIntOrNull),
                breastSide = read("breast_side", BreastSide::fromWire),
                temperatureC10 = read("temperature_c10", String::toIntOrNull),
                name = cell("name")?.let(::undefuse),
                dose = cell("dose")?.let(::undefuse),
                notes = cell("notes")?.let(::undefuse),
            )
        return event.takeUnless { spoiled }
    }

    private fun instant(text: String): Instant? =
        try {
            Instant.parse(text)
        } catch (_: DateTimeParseException) {
            null
        }

    private fun validZone(id: String): Boolean =
        try {
            ZoneId.of(id)
            true
        } catch (_: DateTimeException) {
            false
        }

    private fun undefuse(text: String): String =
        if (text.length > 1 && text[0] == DEFUSE && text[1] in FORMULA_START) text.substring(1) else text

    /** RFC 4180: quoted cells may hold commas, quotes ("") and line breaks; CRLF or LF ends a row. */
    internal fun parse(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var row = mutableListOf<String>()
        val cell = StringBuilder()
        var quoted = false
        var i = 0
        while (i < text.length) {
            val c = text[i]
            when {
                quoted && c == '"' && text.getOrNull(i + 1) == '"' -> {
                    cell.append('"')
                    i++
                }
                quoted && c == '"' -> quoted = false
                quoted -> cell.append(c)
                c == '"' && cell.isEmpty() -> quoted = true
                c == ',' -> {
                    row += cell.toString()
                    cell.clear()
                }
                c == '\r' && text.getOrNull(i + 1) == '\n' -> Unit
                c == '\n' -> {
                    row += cell.toString()
                    cell.clear()
                    rows += row
                    row = mutableListOf()
                }
                else -> cell.append(c)
            }
            i++
        }
        if (cell.isNotEmpty() || row.isNotEmpty()) {
            row += cell.toString()
            rows += row
        }
        return rows
    }
}

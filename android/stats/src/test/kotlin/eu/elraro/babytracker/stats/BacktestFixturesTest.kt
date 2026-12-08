package eu.elraro.babytracker.stats

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.Instant

/** The Kotlin backtest must equal, field for field, the golden files produced by the Go engine. */
class BacktestFixturesTest {
    private val json =
        Json {
            encodeDefaults = true
            explicitNulls = true
        }

    private fun text(
        e: JsonObject,
        key: String,
    ): String? = e[key]?.takeIf { it !is JsonNull }?.jsonPrimitive?.content

    private fun input(file: File): Pair<BacktestInput, JsonElement?> {
        val fixture = Json.parseToJsonElement(file.readText()).jsonObject
        val input = fixture["input"]!!.jsonObject
        val events =
            input["events"]!!.jsonArray.map { element ->
                val e = element.jsonObject
                StatEvent(
                    id = text(e, "id")!!,
                    type = text(e, "type")!!,
                    startedAt = Instant.parse(text(e, "started_at")),
                    endedAt = text(e, "ended_at")?.let(Instant::parse),
                    timezone = text(e, "timezone")!!,
                    sleepKind = text(e, "sleep_kind"),
                )
            }
        val backtest =
            BacktestInput(
                timezone = text(input, "timezone")!!,
                now = Instant.parse(text(input, "now")),
                days = input["days"]!!.jsonPrimitive.int,
                events = events,
            )
        return backtest to fixture["expected"]
    }

    @Test
    fun `every fixture is reproduced exactly`() {
        val files =
            File("../../testdata/backtest")
                .listFiles { f -> f.extension == "json" }
                .orEmpty()
                .sortedBy { it.name }
        assertTrue(files.isNotEmpty())
        var rated = 0
        for (file in files) {
            val (input, expected) = input(file)
            val output = NextSleepBacktest.run(input)
            if (output.hitRatePct != null) rated++
            assertEquals(file.name, expected, json.encodeToJsonElement(output))
        }
        assertTrue(rated > 0)
    }

    @Test
    fun `a period outside 1 to 366 days is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            NextSleepBacktest.run(BacktestInput("Europe/Madrid", Instant.parse("2026-10-08T12:00:00Z"), 0, emptyList()))
        }
    }
}

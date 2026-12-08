package eu.elraro.babytracker.stats

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import java.time.DateTimeException
import java.time.Instant
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

// The backtest of docs/STATISTICS.md §9, step for step like predict.Backtest in Go. Both
// must reproduce every fixture in testdata/backtest.

/** Replays the estimate for sleeps that started in the last [days] days; events reach back [days] + 32 days. */
data class BacktestInput(
    val timezone: String,
    val now: Instant,
    val days: Int,
    val events: List<StatEvent>,
)

@Serializable
data class BacktestLevel(
    val confidence: String,
    val evaluated: Int,
    val hits: Int,
    @SerialName("hit_rate_pct") val hitRatePct: Int?,
)

@Serializable
data class BacktestOutput(
    val days: Int,
    val evaluated: Int,
    @SerialName("no_estimate") val noEstimate: Int,
    val hits: Int,
    @SerialName("hit_rate_pct") val hitRatePct: Int?,
    @SerialName("median_error_s") val medianErrorS: Int?,
    @SerialName("by_confidence") val byConfidence: List<BacktestLevel>,
)

object NextSleepBacktest {
    private const val MIN_EVALUATED = 10
    private const val MIN_PER_LEVEL = 5
    private const val MAX_DAYS = 366
    private const val PERCENT = 100
    private val LEVELS = listOf("high", "moderate", "low")

    private class Replay(
        val confidence: String,
        val hit: Boolean,
        val errorS: Int,
    )

    /**
     * Replays [NextSleep.estimate] at the end of every sleep followed by one that started in the period.
     * @throws IllegalArgumentException for an unknown zone or a bad day count.
     */
    fun run(input: BacktestInput): BacktestOutput {
        val zone =
            try {
                ZoneId.of(input.timezone)
            } catch (e: DateTimeException) {
                throw IllegalArgumentException("predict: invalid timezone", e)
            }
        require(input.days in 1..MAX_DAYS) { "predict: days out of range" }
        val now = input.now.truncatedTo(ChronoUnit.SECONDS)
        // Calendar arithmetic in the zone: the period starts at midnight, whatever the DST.
        val from =
            now
                .atZone(zone)
                .toLocalDate()
                .minusDays(input.days - 1L)
                .atStartOfDay(zone)
                .toInstant()

        var noEstimate = 0
        val replays = mutableListOf<Replay>()
        NextSleep.sessionsAsOf(input.events, now).zipWithNext().forEach { (before, next) ->
            val end = before.end ?: return@forEach
            if (next.start.isBefore(from) || next.start.isAfter(now)) return@forEach
            val estimate = NextSleep.estimate(NextSleepInput(input.timezone, end, input.events))
            if (estimate.status != NextSleep.STATUS_OK) {
                noEstimate++
                return@forEach
            }
            val start = Instant.parse(estimate.windowStart)
            val stop = Instant.parse(estimate.windowEnd)
            val point = Instant.parse(estimate.point)
            replays +=
                Replay(
                    confidence = requireNotNull(estimate.confidence),
                    hit = !next.start.isBefore(start) && !next.start.isAfter(stop),
                    errorS = abs(next.start.epochSecond - point.epochSecond).toInt(),
                )
        }

        val hits = replays.count { it.hit }
        val enough = replays.size >= MIN_EVALUATED
        return BacktestOutput(
            days = input.days,
            evaluated = replays.size,
            noEstimate = noEstimate,
            hits = hits,
            hitRatePct = if (enough) percentOf(hits, replays.size) else null,
            medianErrorS = if (enough) median(replays.map { it.errorS }) else null,
            byConfidence =
                LEVELS.map { level ->
                    val at = replays.filter { it.confidence == level }
                    val levelHits = at.count { it.hit }
                    BacktestLevel(
                        confidence = level,
                        evaluated = at.size,
                        hits = levelHits,
                        hitRatePct = if (at.size >= MIN_PER_LEVEL) percentOf(levelHits, at.size) else null,
                    )
                },
        )
    }

    /** 100·[part]/[n], rounded half up. */
    private fun percentOf(
        part: Int,
        n: Int,
    ): Int = (2 * PERCENT * part + n) / (2 * n)
}

package eu.elraro.babytracker.surfaces

import eu.elraro.babytracker.stats.NextSleep
import java.time.Duration
import java.time.Instant

enum class ReminderKind { BOTTLE, SLEEP }

data class PlannedReminder(
    val kind: ReminderKind,
    val at: Instant,
)

/**
 * When to remind, from the records alone. Planned again after every change, and checked
 * again when the alarm goes off, because the other parent may have logged something since.
 */
object ReminderPlan {
    /** Alarms may go off a little early or late (Doze); this much early still counts. */
    private val EARLY: Duration = Duration.ofMinutes(2)

    /** A reminder that went off this late (phone off, Doze) is no longer useful. */
    private val STALE: Duration = Duration.ofHours(1)

    /** The reminders still to come after [now]. */
    fun plan(
        state: SurfaceState,
        now: Instant,
    ): List<PlannedReminder> {
        if (!state.ready) return emptyList()
        return listOfNotNull(
            bottleDue(state)?.takeIf { it.isAfter(now) }?.let { PlannedReminder(ReminderKind.BOTTLE, it) },
            sleepWindow(state)?.first?.takeIf { it.isAfter(now) }?.let { PlannedReminder(ReminderKind.SLEEP, it) },
        )
    }

    /** Whether the reminder of [kind] should be shown at [now]. Never while the baby sleeps. */
    fun stillDue(
        kind: ReminderKind,
        state: SurfaceState,
        now: Instant,
    ): Boolean {
        if (!state.ready || state.openSleep != null) return false
        return when (kind) {
            ReminderKind.BOTTLE -> {
                val due = bottleDue(state) ?: return false
                !now.isBefore(due.minus(EARLY)) && now.isBefore(due.plus(STALE))
            }
            ReminderKind.SLEEP -> {
                val (start, end) = sleepWindow(state) ?: return false
                !now.isBefore(start.minus(EARLY)) && now.isBefore(end)
            }
        }
    }

    private fun bottleDue(state: SurfaceState): Instant? {
        val minutes = state.settings.bottleReminderMinutes
        if (minutes <= 0) return null
        return state.lastBottle?.startedAt?.plus(Duration.ofMinutes(minutes.toLong()))
    }

    private fun sleepWindow(state: SurfaceState): Pair<Instant, Instant>? {
        if (!state.settings.sleepReminder) return null
        val estimate = state.nextSleep?.takeIf { it.status == NextSleep.STATUS_OK } ?: return null
        val start = estimate.windowStart?.let(Instant::parse) ?: return null
        val end = estimate.windowEnd?.let(Instant::parse) ?: return null
        return start to end
    }
}

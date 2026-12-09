package eu.elraro.babytracker.surfaces

import eu.elraro.babytracker.stats.NextSleep
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.Locale

enum class ReminderKind { BOTTLE, SLEEP, MEDICINE }

/** [slot] tells medicine reminders apart: the index in [SurfaceSettings.medicineReminders]. */
data class PlannedReminder(
    val kind: ReminderKind,
    val at: Instant,
    val slot: Int = 0,
)

/**
 * When to remind, from the records alone. Planned again after every change and after every
 * alarm, and checked again when the alarm goes off, because the other parent may have
 * logged something since.
 */
object ReminderPlan {
    /** Alarms may go off a little early or late (Doze); this much early still counts. */
    private val EARLY: Duration = Duration.ofMinutes(2)

    /** A reminder that went off this late (phone off, Doze) is no longer useful. */
    private val STALE: Duration = Duration.ofHours(1)

    /** A dose is still worth a reminder for longer: it is due all day, not at the minute. */
    private val MEDICINE_STALE: Duration = Duration.ofHours(6)

    /** The reminders still to come after [now]. */
    fun plan(
        state: SurfaceState,
        now: Instant,
        zone: ZoneId,
    ): List<PlannedReminder> {
        if (!state.ready) return emptyList()
        return listOfNotNull(
            bottleDue(state)?.takeIf { it.isAfter(now) }?.let { PlannedReminder(ReminderKind.BOTTLE, it) },
            sleepWindow(state)?.first?.takeIf { it.isAfter(now) }?.let { PlannedReminder(ReminderKind.SLEEP, it) },
        ) +
            medicineSlots(state).map { slot ->
                PlannedReminder(ReminderKind.MEDICINE, nextMedicine(state, slot, now, zone), slot)
            }
    }

    /**
     * Whether the reminder of [kind] should be shown at [now]. Bottle and sleep reminders
     * never while the baby sleeps; a medicine reminder does not wait for a nap to end.
     */
    fun stillDue(
        kind: ReminderKind,
        state: SurfaceState,
        now: Instant,
        zone: ZoneId,
        slot: Int = 0,
    ): Boolean {
        if (!state.ready) return false
        return when (kind) {
            ReminderKind.BOTTLE -> {
                val due = bottleDue(state) ?: return false
                state.openSleep == null && !now.isBefore(due.minus(EARLY)) && now.isBefore(due.plus(STALE))
            }
            ReminderKind.SLEEP -> {
                val (start, end) = sleepWindow(state) ?: return false
                state.openSleep == null && !now.isBefore(start.minus(EARLY)) && now.isBefore(end)
            }
            ReminderKind.MEDICINE -> {
                if (slot !in medicineSlots(state)) return false
                val reminder = state.settings.medicineReminders[slot]
                val today = now.atZone(zone).toLocalDate()
                // Around midnight the alarm may belong to yesterday's dose (late) or tomorrow's (early).
                listOf(today.minusDays(1), today, today.plusDays(1)).any { day ->
                    val due = at(day, reminder, zone)
                    !now.isBefore(due.minus(EARLY)) &&
                        now.isBefore(due.plus(MEDICINE_STALE)) &&
                        !given(state, reminder, day, zone)
                }
            }
        }
    }

    /** Names are compared like the app compares foods: without case or surrounding spaces. */
    fun sameMedicine(
        a: String,
        b: String,
    ): Boolean = normalize(a) == normalize(b)

    private fun normalize(name: String) = name.trim().lowercase(Locale.ROOT)

    /**
     * The slots of the reminders in use, in settings order, whichever baby is on show: each
     * reminder belongs to the baby it was set for.
     */
    private fun medicineSlots(state: SurfaceState): List<Int> =
        state.settings.medicineReminders.indices
            .filter { it < SurfaceSettings.MAX_MEDICINE_REMINDERS }

    /** Today's time if it is still ahead and the medicine is not recorded today; otherwise tomorrow's. */
    private fun nextMedicine(
        state: SurfaceState,
        slot: Int,
        now: Instant,
        zone: ZoneId,
    ): Instant {
        val reminder = state.settings.medicineReminders[slot]
        val today = now.atZone(zone).toLocalDate()
        val todays = at(today, reminder, zone)
        return if (todays.isAfter(now) && !given(state, reminder, today, zone)) {
            todays
        } else {
            at(today.plusDays(1), reminder, zone)
        }
    }

    /** The reminder's time on [day]; a time skipped by a clock change moves forward with it. */
    private fun at(
        day: LocalDate,
        reminder: MedicineReminder,
        zone: ZoneId,
    ): Instant =
        day
            .atTime(LocalTime.ofSecondOfDay(reminder.minuteOfDay.coerceIn(0, MAX_MINUTE) * SECONDS_PER_MINUTE))
            .atZone(zone)
            .toInstant()

    private fun given(
        state: SurfaceState,
        reminder: MedicineReminder,
        day: LocalDate,
        zone: ZoneId,
    ): Boolean {
        val from = day.atStartOfDay(zone).toInstant()
        val to = day.plusDays(1).atStartOfDay(zone).toInstant()
        return state.recentMedicines.any {
            val name = it.name ?: return@any false
            it.babyId == reminder.babyId &&
                sameMedicine(name, reminder.name) &&
                !it.startedAt.isBefore(from) &&
                it.startedAt.isBefore(to)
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

    private const val MAX_MINUTE = 24 * 60 - 1
    private const val SECONDS_PER_MINUTE = 60L
}

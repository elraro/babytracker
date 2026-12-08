package eu.elraro.babytracker.surfaces

import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.stats.NextSleep
import eu.elraro.babytracker.stats.NextSleepEstimate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.Instant

class ReminderPlanTest {
    private val bottleAt = Instant.parse("2026-10-08T09:00:00Z")
    private val bottle = Event("b", "baby", EventType.BOTTLE, bottleAt, timezone = "Europe/Madrid", amountMl = 120)
    private val window =
        NextSleepEstimate(
            status = NextSleep.STATUS_OK,
            windowStart = "2026-10-08T10:30:00Z",
            windowEnd = "2026-10-08T11:15:00Z",
        )
    private val state =
        SurfaceState(
            signedIn = true,
            babyId = "baby",
            lastBottle = bottle,
            nextSleep = window,
            settings = SurfaceSettings(bottleReminderMinutes = 180, sleepReminder = true),
        )
    private val now = Instant.parse("2026-10-08T10:00:00Z")

    @Test
    fun `plans the bottle reminder after the chosen interval and the sleep one at the window start`() {
        assertEquals(
            listOf(
                PlannedReminder(ReminderKind.BOTTLE, Instant.parse("2026-10-08T12:00:00Z")),
                PlannedReminder(ReminderKind.SLEEP, Instant.parse("2026-10-08T10:30:00Z")),
            ),
            ReminderPlan.plan(state, now),
        )
    }

    @Test
    fun `plans nothing that is off, past, signed out or without a usable estimate`() {
        assertEquals(emptyList<PlannedReminder>(), ReminderPlan.plan(state.copy(settings = SurfaceSettings()), now))
        assertEquals(emptyList<PlannedReminder>(), ReminderPlan.plan(state.copy(signedIn = false), now))
        assertEquals(
            listOf(ReminderKind.BOTTLE),
            ReminderPlan
                .plan(
                    state.copy(nextSleep = NextSleepEstimate(NextSleep.STATUS_INSUFFICIENT)),
                    now,
                ).map { it.kind },
        )
        // Both moments have passed.
        assertEquals(emptyList<PlannedReminder>(), ReminderPlan.plan(state, Instant.parse("2026-10-08T12:00:01Z")))
    }

    @Test
    fun `a reminder still applies only around its time and never while the baby sleeps`() {
        val due = bottleAt.plus(Duration.ofHours(3))
        assertTrue(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, due))
        // An inexact alarm a minute early still counts; an hour late does not.
        assertTrue(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, due.minusSeconds(60)))
        assertFalse(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, due.plus(Duration.ofHours(1))))
        // The other parent logged a bottle since: the reminder moved on.
        val newer = state.copy(lastBottle = bottle.copy(startedAt = bottleAt.plus(Duration.ofHours(2))))
        assertFalse(ReminderPlan.stillDue(ReminderKind.BOTTLE, newer, due))

        val inWindow = Instant.parse("2026-10-08T10:45:00Z")
        assertTrue(ReminderPlan.stillDue(ReminderKind.SLEEP, state, inWindow))
        assertFalse(ReminderPlan.stillDue(ReminderKind.SLEEP, state, Instant.parse("2026-10-08T11:15:00Z")))

        val asleep = state.copy(openSleep = Event("s", "baby", EventType.SLEEP, now, timezone = "Europe/Madrid"))
        assertFalse(ReminderPlan.stillDue(ReminderKind.BOTTLE, asleep, due))
        assertFalse(ReminderPlan.stillDue(ReminderKind.SLEEP, asleep, inWindow))
    }
}

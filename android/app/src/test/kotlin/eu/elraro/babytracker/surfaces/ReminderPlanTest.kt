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
import java.time.ZoneId

class ReminderPlanTest {
    private val madrid = ZoneId.of("Europe/Madrid")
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
            ReminderPlan.plan(state, now, madrid),
        )
    }

    @Test
    fun `plans nothing that is off, past, signed out or without a usable estimate`() {
        assertEquals(
            emptyList<PlannedReminder>(),
            ReminderPlan.plan(state.copy(settings = SurfaceSettings()), now, madrid),
        )
        assertEquals(emptyList<PlannedReminder>(), ReminderPlan.plan(state.copy(signedIn = false), now, madrid))
        assertEquals(
            listOf(ReminderKind.BOTTLE),
            ReminderPlan
                .plan(
                    state.copy(nextSleep = NextSleepEstimate(NextSleep.STATUS_INSUFFICIENT)),
                    now,
                    madrid,
                ).map { it.kind },
        )
        // Both moments have passed.
        assertEquals(
            emptyList<PlannedReminder>(),
            ReminderPlan.plan(state, Instant.parse("2026-10-08T12:00:01Z"), madrid),
        )
    }

    @Test
    fun `a reminder still applies only around its time and never while the baby sleeps`() {
        val due = bottleAt.plus(Duration.ofHours(3))
        assertTrue(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, due, madrid))
        // An inexact alarm a minute early still counts; an hour late does not.
        assertTrue(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, due.minusSeconds(60), madrid))
        assertFalse(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, due.plus(Duration.ofHours(1)), madrid))
        // The other parent logged a bottle since: the reminder moved on.
        val newer = state.copy(lastBottle = bottle.copy(startedAt = bottleAt.plus(Duration.ofHours(2))))
        assertFalse(ReminderPlan.stillDue(ReminderKind.BOTTLE, newer, due, madrid))

        val inWindow = Instant.parse("2026-10-08T10:45:00Z")
        assertTrue(ReminderPlan.stillDue(ReminderKind.SLEEP, state, inWindow, madrid))
        assertFalse(ReminderPlan.stillDue(ReminderKind.SLEEP, state, Instant.parse("2026-10-08T11:15:00Z"), madrid))

        val asleep = state.copy(openSleep = Event("s", "baby", EventType.SLEEP, now, timezone = "Europe/Madrid"))
        assertFalse(ReminderPlan.stillDue(ReminderKind.BOTTLE, asleep, due, madrid))
        assertFalse(ReminderPlan.stillDue(ReminderKind.SLEEP, asleep, inWindow, madrid))
    }

    // ---- medicine ----

    private val vitaminD = MedicineReminder("baby", "Vitamin D", 9 * 60)
    private val medicineState = state.copy(settings = SurfaceSettings(medicineReminders = listOf(vitaminD)))

    private fun given(at: String) =
        Event("m$at", "baby", EventType.MEDICATION, Instant.parse(at), timezone = "Europe/Madrid", name = " vitamin d ")

    private fun medicineAt(
        s: SurfaceState,
        at: String,
        zone: ZoneId = madrid,
    ) = ReminderPlan.plan(s, Instant.parse(at), zone).single { it.kind == ReminderKind.MEDICINE }.at

    @Test
    fun `a medicine reminder is planned today before its time and tomorrow after it`() {
        // 9:00 in Madrid is 07:00Z in October (UTC+2).
        assertEquals(Instant.parse("2026-10-08T07:00:00Z"), medicineAt(medicineState, "2026-10-08T05:00:00Z"))
        assertEquals(Instant.parse("2026-10-09T07:00:00Z"), medicineAt(medicineState, "2026-10-08T07:00:00Z"))
        // Just after local midnight (22:30Z on the 7th is 00:30 on the 8th): today's 9:00.
        assertEquals(Instant.parse("2026-10-08T07:00:00Z"), medicineAt(medicineState, "2026-10-07T22:30:00Z"))
        // Each slot gets its own alarm, in settings order.
        val two =
            medicineState.copy(
                settings = SurfaceSettings(medicineReminders = listOf(vitaminD, vitaminD.copy(name = "Iron"))),
            )
        assertEquals(
            listOf(0, 1),
            ReminderPlan
                .plan(two, now, madrid)
                .filter {
                    it.kind == ReminderKind.MEDICINE
                }.map { it.slot },
        )
        // A reminder set for another baby still rings while this one is on show.
        val other = state.copy(settings = SurfaceSettings(medicineReminders = listOf(vitaminD.copy(babyId = "other"))))
        assertEquals(1, ReminderPlan.plan(other, now, madrid).count { it.kind == ReminderKind.MEDICINE })
    }

    @Test
    fun `a medicine already recorded today moves the reminder to tomorrow, yesterday's dose does not`() {
        val givenToday = medicineState.copy(recentMedicines = listOf(given("2026-10-08T05:30:00Z")))
        assertEquals(Instant.parse("2026-10-09T07:00:00Z"), medicineAt(givenToday, "2026-10-08T06:00:00Z"))
        assertFalse(
            ReminderPlan.stillDue(ReminderKind.MEDICINE, givenToday, Instant.parse("2026-10-08T07:00:00Z"), madrid),
        )

        val givenYesterday = medicineState.copy(recentMedicines = listOf(given("2026-10-07T07:05:00Z")))
        assertEquals(Instant.parse("2026-10-08T07:00:00Z"), medicineAt(givenYesterday, "2026-10-08T06:00:00Z"))
        assertTrue(
            ReminderPlan.stillDue(ReminderKind.MEDICINE, givenYesterday, Instant.parse("2026-10-08T07:00:00Z"), madrid),
        )
        // The same medicine given to another baby does not count.
        val twin = medicineState.copy(recentMedicines = listOf(given("2026-10-08T05:30:00Z").copy(babyId = "other")))
        assertTrue(ReminderPlan.stillDue(ReminderKind.MEDICINE, twin, Instant.parse("2026-10-08T07:00:00Z"), madrid))
        // A different medicine does not count.
        val other = medicineState.copy(recentMedicines = listOf(given("2026-10-08T05:30:00Z").copy(name = "Iron")))
        assertTrue(ReminderPlan.stillDue(ReminderKind.MEDICINE, other, Instant.parse("2026-10-08T07:00:00Z"), madrid))
    }

    @Test
    fun `a medicine reminder is still due during a nap and for some hours, then not`() {
        val asleep =
            medicineState.copy(
                openSleep = Event("s", "baby", EventType.SLEEP, now, timezone = "Europe/Madrid"),
            )
        assertTrue(ReminderPlan.stillDue(ReminderKind.MEDICINE, asleep, Instant.parse("2026-10-08T07:00:00Z"), madrid))
        assertTrue(
            ReminderPlan.stillDue(ReminderKind.MEDICINE, medicineState, Instant.parse("2026-10-08T12:59:00Z"), madrid),
        )
        assertFalse(
            ReminderPlan.stillDue(ReminderKind.MEDICINE, medicineState, Instant.parse("2026-10-08T13:00:00Z"), madrid),
        )
        assertFalse(
            ReminderPlan.stillDue(ReminderKind.MEDICINE, medicineState, Instant.parse("2026-10-08T06:50:00Z"), madrid),
        )
        // A slot that no longer exists.
        assertFalse(
            ReminderPlan.stillDue(
                ReminderKind.MEDICINE,
                medicineState,
                Instant.parse("2026-10-08T07:00:00Z"),
                madrid,
                1,
            ),
        )
    }

    @Test
    fun `a late-evening reminder delivered after midnight still belongs to its day`() {
        val late =
            state.copy(
                settings =
                    SurfaceSettings(
                        medicineReminders =
                            listOf(
                                vitaminD.copy(
                                    minuteOfDay =
                                        23 * 60 + 30,
                                ),
                            ),
                    ),
            )
        // 23:30 on the 8th is 21:30Z; delivered at 00:10 on the 9th (22:10Z).
        assertTrue(ReminderPlan.stillDue(ReminderKind.MEDICINE, late, Instant.parse("2026-10-08T22:10:00Z"), madrid))
        val givenLate = late.copy(recentMedicines = listOf(given("2026-10-08T21:40:00Z")))
        assertFalse(
            ReminderPlan.stillDue(ReminderKind.MEDICINE, givenLate, Instant.parse("2026-10-08T22:10:00Z"), madrid),
        )
    }

    @Test
    fun `clock changes in Madrid keep the local time and skip none`() {
        // Spring: 29 March 2026, 02:00 becomes 03:00. A 02:30 reminder moves to 03:30 (01:30Z).
        val night =
            state.copy(
                settings =
                    SurfaceSettings(
                        medicineReminders =
                            listOf(
                                vitaminD.copy(
                                    minuteOfDay =
                                        2 * 60 + 30,
                                ),
                            ),
                    ),
            )
        assertEquals(Instant.parse("2026-03-29T01:30:00Z"), medicineAt(night, "2026-03-28T23:30:00Z"))
        // 9:00 is 08:00Z the day before (UTC+1) and 07:00Z the day after (UTC+2).
        assertEquals(Instant.parse("2026-03-28T08:00:00Z"), medicineAt(medicineState, "2026-03-28T05:00:00Z"))
        assertEquals(Instant.parse("2026-03-30T07:00:00Z"), medicineAt(medicineState, "2026-03-29T08:00:00Z"))
        // Autumn: 25 October 2026, 03:00 becomes 02:00 again. 02:30 happens twice; the first counts.
        assertEquals(Instant.parse("2026-10-25T00:30:00Z"), medicineAt(night, "2026-10-24T22:30:00Z"))
        assertEquals(Instant.parse("2026-10-26T08:00:00Z"), medicineAt(medicineState, "2026-10-25T09:00:00Z"))
        // A dose recorded in another zone counts for the day it falls on here.
        val abroad =
            medicineState.copy(
                recentMedicines = listOf(given("2026-10-08T05:30:00Z").copy(timezone = "America/New_York")),
            )
        assertEquals(Instant.parse("2026-10-09T07:00:00Z"), medicineAt(abroad, "2026-10-08T06:00:00Z"))
    }
}

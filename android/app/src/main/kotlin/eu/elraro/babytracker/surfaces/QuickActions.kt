package eu.elraro.babytracker.surfaces

import eu.elraro.babytracker.data.repository.EventLookups
import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.data.repository.SaveResult
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.TimeSource
import javax.inject.Inject
import javax.inject.Singleton

/** One-tap actions from outside the app, for the first baby, through [EventRepository] like the app. */
@Singleton
class QuickActions
    @Inject
    constructor(
        private val source: SurfaceSource,
        private val events: EventRepository,
        private val lookups: EventLookups,
        private val time: TimeSource,
    ) {
        /** Ends the sleep in progress; null when signed out or without a baby. */
        suspend fun wake(): SaveResult? {
            val state = source.snapshot().takeIf { it.ready } ?: return null
            return events.endSleep(state.babyId!!)
        }

        /** Starts a sleep, or ends the one in progress. */
        suspend fun toggleSleep(): SaveResult? {
            val state = source.snapshot().takeIf { it.ready } ?: return null
            val baby = state.babyId!!
            return if (state.openSleep != null) events.endSleep(baby) else events.startSleep(baby)
        }

        /**
         * Records the medicine of reminder [slot] now, with the dose it was last given with.
         * Nothing if that reminder is gone or already recorded today.
         */
        suspend fun medicineGiven(slot: Int): SaveResult? {
            val state = source.snapshot().takeIf { it.ready } ?: return null
            val reminder = state.settings.medicineReminders.getOrNull(slot) ?: return null
            if (!ReminderPlan.stillDue(ReminderKind.MEDICINE, state, time.now(), time.zone(), slot)) return null
            val baby = reminder.babyId
            val dose = lookups.lastNamed(baby, EventType.MEDICATION, reminder.name)?.dose
            return events.create(events.newEvent(baby, EventType.MEDICATION).copy(name = reminder.name, dose = dose))
        }
    }

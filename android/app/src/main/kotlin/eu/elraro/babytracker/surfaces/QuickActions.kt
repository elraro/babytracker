package eu.elraro.babytracker.surfaces

import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.data.repository.SaveResult
import javax.inject.Inject
import javax.inject.Singleton

/** One-tap actions from outside the app, for the first baby, through [EventRepository] like the app. */
@Singleton
class QuickActions
    @Inject
    constructor(
        private val source: SurfaceSource,
        private val events: EventRepository,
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
    }

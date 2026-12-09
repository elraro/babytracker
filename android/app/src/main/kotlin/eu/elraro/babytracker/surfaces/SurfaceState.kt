package eu.elraro.babytracker.surfaces

import eu.elraro.babytracker.data.repository.BabySelection
import eu.elraro.babytracker.data.repository.EventLookups
import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.data.repository.namesWhenSeveral
import eu.elraro.babytracker.data.session.SessionState
import eu.elraro.babytracker.data.session.SessionStore
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.TimeSource
import eu.elraro.babytracker.stats.NextSleep
import eu.elraro.babytracker.stats.NextSleepEstimate
import eu.elraro.babytracker.stats.NextSleepInput
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.time.Duration
import javax.inject.Inject
import javax.inject.Singleton

/** What the widget, the notifications, the tile and the reminders show: read from Room only. */
data class SurfaceState(
    val signedIn: Boolean = false,
    /** The first baby, as everywhere in the app; null before one exists. */
    val babyId: String? = null,
    val lastBottle: Event? = null,
    val lastDiaper: Event? = null,
    val openSleep: Event? = null,
    val lastSleep: Event? = null,
    val nextSleep: NextSleepEstimate? = null,
    val settings: SurfaceSettings = SurfaceSettings(),
    /** Medicines recorded in the last few days, for the medicine reminders. */
    val recentMedicines: List<Event> = emptyList(),
    /** Each baby's name by ID when the family has more than one, for the medicine reminders. */
    val babyNames: Map<String, String> = emptyMap(),
    /** Signed out on purpose (not an expired session, which keeps the account for the login form). */
    val signedOut: Boolean = false,
) {
    val ready: Boolean get() = signedIn && babyId != null
}

@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class SurfaceSource
    @Inject
    constructor(
        private val session: SessionStore,
        private val selection: BabySelection,
        private val events: EventRepository,
        private val lookups: EventLookups,
        private val settings: SurfaceSettingsStore,
        private val time: TimeSource,
    ) {
        /** Changes whenever any of its parts does, wherever the change came from (this phone or sync). */
        val state: Flow<SurfaceState> =
            combine(
                session.state.distinctUntilChanged(),
                selection.baby.map { it?.id }.distinctUntilChanged(),
                settings.settings,
                selection.all.map(::namesWhenSeveral).distinctUntilChanged(),
            ) { session, babyId, settings, names -> Parts(session, babyId, settings, names) }
                .flatMapLatest { parts ->
                    val session = parts.session
                    val babyId = parts.babyId
                    val settings = parts.settings
                    val names = parts.babyNames
                    val signedIn = session is SessionState.SignedIn
                    if (!signedIn || babyId == null) {
                        val signedOut = session is SessionState.SignedOut && session.lastAccount == null
                        return@flatMapLatest flowOf(
                            SurfaceState(
                                signedIn,
                                babyId,
                                settings = settings,
                                babyNames = names,
                                signedOut = signedOut,
                            ),
                        )
                    }
                    combine(
                        events.observeLatest(babyId, EventType.BOTTLE),
                        events.observeLatest(babyId, EventType.DIAPER),
                        events.observeOpenSleep(babyId),
                        events.observeLatest(babyId, EventType.SLEEP),
                        combine(
                            nextSleep(babyId),
                            recentMedicines(settings.medicineReminders.map { it.babyId }),
                            ::Pair,
                        ),
                    ) { bottle, diaper, open, last, (next, medicines) ->
                        SurfaceState(true, babyId, bottle, diaper, open, last, next, settings, medicines, names)
                    }
                }.distinctUntilChanged()

        suspend fun snapshot(): SurfaceState = state.first()

        private fun nextSleep(babyId: String): Flow<NextSleepEstimate?> {
            val now = time.now()
            return events
                // Open-ended: the process may live for days, and every later record must count.
                .observeForStats(babyId, now.minus(HISTORY), now.plus(FUTURE))
                .map { NextSleep.estimate(NextSleepInput(time.zone().id, time.now(), it)) }
        }

        /**
         * Recent medicines of every baby a reminder is set for, whichever baby is on show. A
         * lower bound only: the process may live for days, and later records keep arriving.
         */
        private fun recentMedicines(babyIds: List<String>): Flow<List<Event>> {
            val from = time.now().minus(MEDICINE_LOOKBACK)
            val flows = babyIds.distinct().map { lookups.observeSince(it, EventType.MEDICATION, from) }
            return if (flows.isEmpty()) flowOf(emptyList()) else combine(flows) { lists -> lists.flatMap { it } }
        }

        private companion object {
            val MEDICINE_LOOKBACK: Duration = Duration.ofDays(2)

            // The estimate looks back 30 days; two more so that the first windows are complete.
            val HISTORY: Duration = Duration.ofDays(NextSleep.LOOKBACK_DAYS + 2L)
            val FUTURE: Duration = Duration.ofDays(3650)
        }
    }

private data class Parts(
    val session: SessionState,
    val babyId: String?,
    val settings: SurfaceSettings,
    val babyNames: Map<String, String>,
)

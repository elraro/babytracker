package eu.elraro.babytracker.data.repository

import eu.elraro.babytracker.data.local.AppDatabase
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read-only views of the events that the screens, the export and the reminders need besides the timeline.
 * Writes go through [EventRepository].
 */
@Singleton
class EventLookups
    @Inject
    constructor(
        private val db: AppDatabase,
    ) {
        private val events get() = db.eventDao()

        /** Every live event of [babyId], for the CSV export. */
        suspend fun all(babyId: String): List<Event> = events.allLive(babyId).mapNotNull { it.toDomain() }

        fun observeMeasurements(babyId: String): Flow<List<Event>> =
            events.observeMeasurements(babyId).map { rows -> rows.mapNotNull { it.toDomain() } }

        fun observeOpenBreastfeed(babyId: String): Flow<Event?> =
            events.observeOpenBreastfeed(babyId).map { it?.toDomain() }

        /** Names already used for [type], most recent first, offered as one-tap choices. */
        fun observeNames(
            babyId: String,
            type: EventType,
        ): Flow<List<String>> = events.observeNames(babyId, type.wire, MAX_SUGGESTED_NAMES)

        /** IDs of the food records that were the first time that food was eaten. */
        fun observeFirstFoods(babyId: String): Flow<Set<String>> = events.observeFirstFoods(babyId).map { it.toSet() }

        suspend fun lastNamed(
            babyId: String,
            type: EventType,
            name: String,
        ): Event? = events.latestNamed(babyId, type.wire, name)?.toDomain()

        /** Live events of [type] that started at or after [from], oldest first. */
        fun observeSince(
            babyId: String,
            type: EventType,
            from: Instant,
        ): Flow<List<Event>> =
            events.observeSince(babyId, type.wire, from.toEpochMilli()).map { rows ->
                rows.mapNotNull { it.toDomain() }
            }

        private companion object {
            const val MAX_SUGGESTED_NAMES = 8
        }
    }

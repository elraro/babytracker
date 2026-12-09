package eu.elraro.babytracker.data.repository

import eu.elraro.babytracker.data.local.AppDatabase
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Read-only views of the events that the Today screen needs besides the timeline.
 * Writes go through [EventRepository].
 */
@Singleton
class EventLookups
    @Inject
    constructor(
        private val db: AppDatabase,
    ) {
        private val events get() = db.eventDao()

        fun observeOpenBreastfeed(babyId: String): Flow<Event?> =
            events.observeOpenBreastfeed(babyId).map { it?.toDomain() }

        /** Names already used for [type], most recent first, offered as one-tap choices. */
        fun observeNames(
            babyId: String,
            type: EventType,
        ): Flow<List<String>> = events.observeNames(babyId, type.wire, MAX_SUGGESTED_NAMES)

        /** IDs of the food records that were the first time that food was eaten. */
        fun observeFirstFoods(babyId: String): Flow<Set<String>> = events.observeFirstFoods(babyId).map { it.toSet() }

        private companion object {
            const val MAX_SUGGESTED_NAMES = 8
        }
    }

package eu.elraro.babytracker.data.repository

import androidx.room.withTransaction
import eu.elraro.babytracker.data.local.AppDatabase
import eu.elraro.babytracker.data.local.EventEntity
import eu.elraro.babytracker.data.sync.SyncRequester
import eu.elraro.babytracker.domain.BreastSide
import eu.elraro.babytracker.domain.DiaperKind
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventProblem
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.Ids
import eu.elraro.babytracker.domain.MAX_NOTES_LENGTH
import eu.elraro.babytracker.domain.SleepKind
import eu.elraro.babytracker.domain.SleepRules
import eu.elraro.babytracker.domain.TimeSource
import eu.elraro.babytracker.domain.problem
import eu.elraro.babytracker.stats.StatEvent
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

sealed interface SaveResult {
    data class Saved(
        val event: Event,
    ) : SaveResult

    data class Invalid(
        val problem: EventProblem,
    ) : SaveResult

    /** The sleep session would overlap [other]; nothing was saved. */
    data class OverlapsSleep(
        val other: Event,
    ) : SaveResult

    /** The event no longer exists on this device. */
    data object NotFound : SaveResult
}

/** What [EventRepository.import] did with each record of a file. */
data class ImportResult(
    val added: Int,
    val duplicates: Int,
    val refused: Int,
)

/**
 * The only way the app changes events. Every change is written to Room together with a
 * queued mutation in one transaction; the network is never involved (AGENTS.md §8).
 */
@Singleton
class EventRepository
    @Inject
    constructor(
        private val db: AppDatabase,
        private val time: TimeSource,
        private val sync: SyncRequester,
    ) {
        private val events get() = db.eventDao()

        /** Events touching [from, to), including sleep that began before [from]. */
        fun observeTouching(
            babyId: String,
            from: Instant,
            to: Instant,
        ): Flow<List<Event>> =
            events
                .observeTouching(babyId, from.toEpochMilli(), to.toEpochMilli())
                .map { rows -> rows.mapNotNull { it.toDomain() } }

        /** What the statistics engine needs for [from, to): see [StatEvent]. */
        fun observeForStats(
            babyId: String,
            from: Instant,
            to: Instant,
        ): Flow<List<StatEvent>> =
            events.observeTouching(babyId, from.toEpochMilli(), to.toEpochMilli()).map { rows ->
                rows.map {
                    StatEvent(
                        id = it.id,
                        type = it.type,
                        startedAt = Instant.ofEpochMilli(it.startedAt),
                        endedAt = it.endedAt?.let(Instant::ofEpochMilli),
                        timezone = it.timezone,
                        amountMl = it.amountMl,
                        diaperKind = it.diaperKind,
                        sleepKind = it.sleepKind,
                    )
                }
            }

        fun observeLatest(
            babyId: String,
            type: EventType,
        ): Flow<Event?> = events.observeLatest(babyId, type.wire).map { it?.toDomain() }

        fun observeOpenSleep(babyId: String): Flow<Event?> = events.observeOpenSleep(babyId).map { it?.toDomain() }

        /**
         * Starts feeding on [side] now. A feed still going on is ended at the same moment,
         * so switching sides is one tap and leaves one record per side.
         */
        suspend fun startBreastfeed(
            babyId: String,
            side: BreastSide,
        ): SaveResult {
            val started = newEvent(babyId, EventType.BREASTFEED).copy(breastSide = side)
            return db
                .withTransaction {
                    events.openBreastfeed(babyId)?.let { open -> write(open.closedAt(time.now()), open) }
                    val new = started.toEntity()
                    write(new, null)
                    SaveResult.Saved(new.toDomain()!!)
                }.also(::requestSyncIfSaved)
        }

        /** Ends the feed going on now; [SaveResult.NotFound] if there is none. */
        suspend fun endBreastfeed(babyId: String): SaveResult =
            db
                .withTransaction {
                    val open = events.openBreastfeed(babyId) ?: return@withTransaction SaveResult.NotFound
                    val closed = open.closedAt(time.now())
                    write(closed, open)
                    SaveResult.Saved(closed.toDomain()!!)
                }.also(::requestSyncIfSaved)

        /** A bottle now, or [ago] before now ("5 min ago" in the quick sheet). */
        suspend fun logBottle(
            babyId: String,
            amountMl: Int,
            ago: Duration = Duration.ZERO,
        ): SaveResult = create(newEvent(babyId, EventType.BOTTLE, ago).copy(amountMl = amountMl))

        suspend fun logDiaper(
            babyId: String,
            kind: DiaperKind,
            ago: Duration = Duration.ZERO,
        ): SaveResult = create(newEvent(babyId, EventType.DIAPER, ago).copy(diaperKind = kind))

        /** Opens a sleep session now. Fails with [SaveResult.OverlapsSleep] if one is already open. */
        suspend fun startSleep(babyId: String): SaveResult {
            val event = newEvent(babyId, EventType.SLEEP)
            return create(event.copy(sleepKind = SleepRules.suggestKind(event.startedAt, time.zone())))
        }

        /** Closes the open session now; returns [SaveResult.NotFound] if the baby is not asleep. */
        suspend fun endSleep(babyId: String): SaveResult =
            db
                .withTransaction {
                    val open = events.openSleep(babyId) ?: return@withTransaction SaveResult.NotFound
                    val closed = open.closedAt(time.now())
                    write(closed, open)
                    SaveResult.Saved(closed.toDomain()!!)
                }.also(::requestSyncIfSaved)

        /**
         * Adds [imported] (from [eu.elraro.babytracker.domain.EventsCsvReader]) to [babyId] with
         * new IDs, in one transaction. A record with the same type and start, to the second, as
         * one already there (or earlier in the file) is skipped, so importing a file twice adds
         * nothing; invalid records and sleep that would overlap are refused, as when typed in.
         */
        suspend fun import(
            babyId: String,
            imported: List<Event>,
        ): ImportResult {
            fun key(e: Event) = "${e.type.wire} ${e.startedAt.epochSecond}"
            val result =
                db.withTransaction {
                    val seen = events.allLive(babyId).mapNotNull { it.toDomain() }.mapTo(HashSet(), ::key)
                    var added = 0
                    var duplicates = 0
                    var refused = 0
                    for (row in imported) {
                        val event = row.copy(id = Ids.uuidV7(time.now()), babyId = babyId, version = 0)
                        val new = event.toEntity()
                        when {
                            key(event) in seen -> duplicates++
                            event.problem() != null || overlappingEntity(new) != null -> refused++
                            else -> {
                                write(new, null)
                                seen += key(event)
                                added++
                            }
                        }
                    }
                    ImportResult(added, duplicates, refused)
                }
            if (result.added > 0) sync.requestSync()
            return result
        }

        /** A blank event for [type] at the current time and zone; not saved yet. */
        fun newEvent(
            babyId: String,
            type: EventType,
            ago: Duration = Duration.ZERO,
        ): Event {
            val now = time.now()
            return Event(
                id = Ids.uuidV7(now),
                babyId = babyId,
                type = type,
                startedAt = now.minus(ago),
                timezone = time.zone().id,
            )
        }

        suspend fun create(event: Event): SaveResult = save(event, mustExist = false)

        suspend fun update(event: Event): SaveResult = save(event, mustExist = true)

        private suspend fun save(
            event: Event,
            mustExist: Boolean,
        ): SaveResult {
            event.problem()?.let { return SaveResult.Invalid(it) }
            return db
                .withTransaction {
                    val old = events.get(event.id)?.takeIf { it.deletedAt == null }
                    if (mustExist && old == null) return@withTransaction SaveResult.NotFound
                    // The version always comes from the stored row, never from a stale UI copy.
                    val new = event.toEntity().copy(version = old?.version ?: 0)
                    overlappingSleep(new)?.let { return@withTransaction SaveResult.OverlapsSleep(it) }
                    write(new, old)
                    SaveResult.Saved(new.toDomain()!!)
                }.also(::requestSyncIfSaved)
        }

        /**
         * Joins the sleep [id] with every sleep that overlaps it, as two phones recording the
         * same sleep do: the session kept is [id], stretched from the earliest start to the
         * latest end (open if any of them is), night if any of them is, with the notes of all.
         * The others are deleted. One transaction; the deletions are queued before the update.
         */
        suspend fun mergeOverlapping(id: String): SaveResult =
            db
                .withTransaction {
                    val kept =
                        events.get(id)?.takeIf { it.deletedAt == null && it.type == EventType.SLEEP.wire }
                            ?: return@withTransaction SaveResult.NotFound
                    var merged = kept
                    val now = time.now()
                    while (true) {
                        val other = overlappingEntity(merged) ?: break
                        merged = union(merged, other)
                        events.upsert(other.copy(deletedAt = now.toEpochMilli()))
                        db.pendingMutationDao().insert(
                            pendingMutation("event", other.id, "delete", null, other.version, now),
                        )
                    }
                    write(merged, kept)
                    SaveResult.Saved(merged.toDomain()!!)
                }.also(::requestSyncIfSaved)

        private fun union(
            a: EventEntity,
            b: EventEntity,
        ): EventEntity {
            val notes = listOfNotNull(a.notes, b.notes).map(String::trim).filter(String::isNotEmpty).distinct()
            return a.copy(
                startedAt = minOf(a.startedAt, b.startedAt),
                endedAt = if (a.endedAt == null || b.endedAt == null) null else maxOf(a.endedAt, b.endedAt),
                sleepKind =
                    if (SleepKind.NIGHT.wire in
                        setOf(a.sleepKind, b.sleepKind)
                    ) {
                        SleepKind.NIGHT.wire
                    } else {
                        a.sleepKind
                    },
                notes = notes.joinToString("\n").ifEmpty { null }?.take(MAX_NOTES_LENGTH),
            )
        }

        /** Marks the event deleted. It stays on the device so the deletion can be undone. */
        suspend fun delete(id: String) {
            val deleted =
                db.withTransaction {
                    val old = events.get(id)?.takeIf { it.deletedAt == null } ?: return@withTransaction false
                    val now = time.now()
                    events.upsert(old.copy(deletedAt = now.toEpochMilli()))
                    db.pendingMutationDao().insert(pendingMutation("event", id, "delete", null, old.version, now))
                    true
                }
            if (deleted) sync.requestSync()
        }

        private fun requestSyncIfSaved(result: SaveResult) {
            if (result is SaveResult.Saved) sync.requestSync()
        }

        /** Undoes [delete]. */
        suspend fun restore(id: String): SaveResult =
            db
                .withTransaction {
                    val deleted = events.get(id) ?: return@withTransaction SaveResult.NotFound
                    val restored = deleted.copy(deletedAt = null)
                    if (deleted.deletedAt != null) {
                        overlappingSleep(restored)?.let { return@withTransaction SaveResult.OverlapsSleep(it) }
                        events.upsert(restored)
                        db.pendingMutationDao().insert(
                            pendingMutation("event", id, "restore", null, deleted.version, time.now()),
                        )
                    }
                    SaveResult.Saved(restored.toDomain()!!)
                }.also(::requestSyncIfSaved)

        private suspend fun overlappingSleep(event: EventEntity): Event? = overlappingEntity(event)?.toDomain()

        private suspend fun overlappingEntity(event: EventEntity): EventEntity? {
            if (event.type != EventType.SLEEP.wire) return null
            return events.findOverlappingSleep(
                babyId = event.babyId,
                excludeId = event.id,
                start = event.startedAt,
                end = event.endedAt ?: Long.MAX_VALUE,
            )
        }

        /** Stores [new] and queues what changed relative to [old] (null = creation). */
        private suspend fun write(
            new: EventEntity,
            old: EventEntity?,
        ) {
            val fields = if (old == null) new.createFields() else new.changedFields(old)
            if (old != null && fields.isEmpty()) return
            events.upsert(new)
            db.pendingMutationDao().insert(
                pendingMutation("event", new.id, "upsert", fields, baseVersion = old?.version ?: 0, now = time.now()),
            )
        }
    }

/** The session ended at [now], or at its start if that lies in the future (edited, or a clock that moved). */
private fun EventEntity.closedAt(now: Instant): EventEntity =
    copy(endedAt = maxOf(now, Instant.ofEpochMilli(startedAt)).toEpochMilli())

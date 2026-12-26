package eu.elraro.babytracker.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.FakeTime
import eu.elraro.babytracker.data.local.AppDatabase
import eu.elraro.babytracker.data.local.PendingMutationEntity
import eu.elraro.babytracker.data.repository.BabyRepository
import eu.elraro.babytracker.data.repository.EventLookups
import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.data.repository.ImportResult
import eu.elraro.babytracker.data.repository.SaveResult
import eu.elraro.babytracker.data.repository.toEntity
import eu.elraro.babytracker.domain.BreastSide
import eu.elraro.babytracker.domain.DiaperKind
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventProblem
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.SleepKind
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class EventRepositoryTest {
    private val db =
        Room
            .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    private val time = FakeTime()
    private var syncRequests = 0
    private val repo = EventRepository(db, time) { syncRequests++ }
    private val lookups = EventLookups(db)
    private val baby = "baby-1"

    @After
    fun tearDown() = db.close()

    private suspend fun queue(): List<PendingMutationEntity> = db.pendingMutationDao().nextBatch(1000)

    private fun PendingMutationEntity.fields(): JsonObject = Json.parseToJsonElement(fieldsJson!!).jsonObject

    private fun SaveResult.event(): Event = (this as SaveResult.Saved).event

    @Test
    fun `a bottle or diaper logged a few minutes ago starts then and is queued with that time`() =
        runTest {
            val bottle = repo.logBottle(baby, 90, Duration.ofMinutes(10)).event()
            assertEquals(time.now.minus(Duration.ofMinutes(10)), bottle.startedAt)
            val diaper = repo.logDiaper(baby, DiaperKind.WET, Duration.ofMinutes(5)).event()
            assertEquals(time.now.minus(Duration.ofMinutes(5)), diaper.startedAt)
            val sent = queue().first { it.entityId == bottle.id }.fields()
            assertEquals(bottle.startedAt.toString(), sent["started_at"]!!.jsonPrimitive.content)
        }

    @Test
    fun `a bottle is stored and queued with exactly the fields the server needs`() =
        runTest {
            val saved = repo.logBottle(baby, 120).event()

            assertEquals(saved, repo.observeLatest(baby, EventType.BOTTLE).first())
            assertEquals(time.now, saved.startedAt)
            assertEquals("Europe/Madrid", saved.timezone)
            assertEquals(0, saved.version)

            val mutation = queue().single()
            assertEquals(
                listOf("event", saved.id, "upsert", 0),
                mutation.run { listOf(entity, entityId, op, baseVersion) },
            )
            assertEquals(false, mutation.sent)
            assertEquals(
                mapOf(
                    "baby_id" to baby,
                    "type" to "bottle",
                    "started_at" to "2026-10-08T12:30:00Z",
                    "timezone" to "Europe/Madrid",
                    "amount_ml" to "120",
                ),
                mutation.fields().mapValues { it.value.jsonPrimitive.content },
            )
        }

    @Test
    fun `an edit queues only the changed fields and a cleared field as null`() =
        runTest {
            val created =
                repo
                    .create(
                        repo.newEvent(baby, EventType.BOTTLE).copy(amountMl = 120, notes = "sleepy"),
                    ).event()
            // Pretend the server has acknowledged it as version 3.
            db.eventDao().upsert(db.eventDao().get(created.id)!!.copy(version = 3))

            // The UI copy still says version 0; the stored version must win.
            repo.update(created.copy(amountMl = 150, notes = " ")).event()

            val edit = queue().last()
            assertEquals(3, edit.baseVersion)
            assertEquals(setOf("amount_ml", "notes"), edit.fields().keys)
            assertEquals("150", edit.fields()["amount_ml"]!!.jsonPrimitive.content)
            assertEquals(JsonNull, edit.fields()["notes"])
            assertEquals(3, db.eventDao().get(created.id)!!.version)

            // Saving without changes queues nothing.
            repo.update(repo.observeLatest(baby, EventType.BOTTLE).first()!!)
            assertEquals(2, queue().size)
        }

    @Test
    fun `invalid events are refused and leave no trace`() =
        runTest {
            assertEquals(SaveResult.Invalid(EventProblem.AMOUNT_OUT_OF_RANGE), repo.logBottle(baby, 0))
            assertEquals(
                SaveResult.NotFound,
                repo.update(repo.newEvent(baby, EventType.DIAPER).copy(diaperKind = DiaperKind.WET)),
            )
            assertTrue(queue().isEmpty())
            assertNull(repo.observeLatest(baby, EventType.BOTTLE).first())
        }

    @Test
    fun `delete hides the event and restore brings it back, each queued`() =
        runTest {
            val diaper = repo.logDiaper(baby, DiaperKind.BOTH).event()

            repo.delete(diaper.id)
            assertNull(repo.observeLatest(baby, EventType.DIAPER).first())
            repo.delete(diaper.id) // a second delete is a no-op
            assertEquals(SaveResult.NotFound, repo.update(diaper.copy(diaperKind = DiaperKind.WET)))

            assertEquals(diaper, repo.restore(diaper.id).event())
            assertEquals(diaper, repo.observeLatest(baby, EventType.DIAPER).first())
            assertEquals(listOf("upsert", "delete", "restore"), queue().map { it.op })
            // Every change asks for a background sync.
            assertEquals(3, syncRequests)
            assertEquals(SaveResult.NotFound, repo.restore("missing"))
        }

    @Test
    fun `sleep and wake open and close one session`() =
        runTest {
            time.now = Instant.parse("2026-10-08T08:15:00Z") // 10:15 in Madrid
            val started = repo.startSleep(baby).event()
            assertEquals(SleepKind.NAP, started.sleepKind)
            assertEquals(started, repo.observeOpenSleep(baby).first())

            // SLEEP while already asleep is refused.
            assertEquals(SaveResult.OverlapsSleep(started), repo.startSleep(baby))

            time.advance(Duration.ofMinutes(50))
            val ended = repo.endSleep(baby).event()
            assertEquals(started.id, ended.id)
            assertEquals(Instant.parse("2026-10-08T09:05:00Z"), ended.endedAt)
            assertNull(repo.observeOpenSleep(baby).first())
            assertEquals(SaveResult.NotFound, repo.endSleep(baby))

            val wake = queue().last()
            assertEquals(
                mapOf("ended_at" to "2026-10-08T09:05:00Z"),
                wake.fields().mapValues { it.value.jsonPrimitive.content },
            )
        }

    @Test
    fun `bedtime is suggested as night and may cross midnight`() =
        runTest {
            time.now = Instant.parse("2026-10-08T19:40:00Z") // 21:40 in Madrid
            assertEquals(SleepKind.NIGHT, repo.startSleep(baby).event().sleepKind)
            time.now = Instant.parse("2026-10-09T05:10:00Z")
            val night = repo.endSleep(baby).event()

            val zone = ZoneId.of("Europe/Madrid")
            val day = LocalDate.of(2026, 10, 9)
            val from = day.atStartOfDay(zone).toInstant()
            val to = day.plusDays(1).atStartOfDay(zone).toInstant()
            // The night belongs to the 9th as well, although it started on the 8th.
            assertEquals(listOf(night), repo.observeTouching(baby, from, to).first())
        }

    @Test
    fun `waking never produces a negative duration`() =
        runTest {
            val started = repo.startSleep(baby).event()
            time.advance(Duration.ofMinutes(-5)) // the device clock was moved back
            assertEquals(started.startedAt, repo.endSleep(baby).event().endedAt)
        }

    @Test
    fun `a sleep session that overlaps another is not saved`() =
        runTest {
            fun nap(
                start: String,
                end: String?,
            ) = repo.newEvent(baby, EventType.SLEEP).copy(
                startedAt = Instant.parse(start),
                endedAt = end?.let(Instant::parse),
                sleepKind = SleepKind.NAP,
            )
            val morning = repo.create(nap("2026-10-08T08:00:00Z", "2026-10-08T09:00:00Z")).event()
            val before = queue().size

            assertEquals(
                SaveResult.OverlapsSleep(morning),
                repo.create(nap("2026-10-08T08:30:00Z", "2026-10-08T09:30:00Z")),
            )
            assertEquals(SaveResult.OverlapsSleep(morning), repo.create(nap("2026-10-08T07:00:00Z", null)))
            assertEquals(before, queue().size)

            // Back-to-back sessions are fine, and a session may be edited within its own slot.
            val second = repo.create(nap("2026-10-08T09:00:00Z", "2026-10-08T10:00:00Z")).event()
            assertTrue(repo.update(morning.copy(startedAt = Instant.parse("2026-10-08T08:10:00Z"))) is SaveResult.Saved)
            assertEquals(
                SaveResult.OverlapsSleep(second),
                repo.update(morning.copy(endedAt = Instant.parse("2026-10-08T09:30:00Z"))),
            )

            // Undoing a deletion must not create an overlap either.
            repo.delete(second.id)
            val replacement = repo.create(nap("2026-10-08T09:15:00Z", "2026-10-08T09:45:00Z")).event()
            assertEquals(SaveResult.OverlapsSleep(replacement), repo.restore(second.id))
        }

    @Test
    fun `sleeps recorded on two phones are merged into one`() =
        runTest {
            // Downloaded rows: the repository would not have let this phone record an overlap.
            fun stored(
                id: String,
                start: String,
                end: String?,
                kind: SleepKind,
                notes: String? = null,
            ) = repo
                .newEvent(baby, EventType.SLEEP)
                .copy(
                    id = id,
                    startedAt = Instant.parse(start),
                    endedAt = end?.let(Instant::parse),
                    sleepKind = kind,
                    notes = notes,
                    version = 1,
                ).toEntity()
                .copy(version = 1)
            db.eventDao().upsert(stored("a", "2026-10-07T19:00:00Z", "2026-10-08T05:00:00Z", SleepKind.NAP, "Mine"))
            db.eventDao().upsert(stored("b", "2026-10-07T19:10:00Z", "2026-10-08T05:30:00Z", SleepKind.NIGHT, "Theirs"))
            db.eventDao().upsert(stored("c", "2026-10-08T05:20:00Z", "2026-10-08T05:40:00Z", SleepKind.NAP))
            db.eventDao().upsert(stored("d", "2026-10-08T08:00:00Z", "2026-10-08T09:00:00Z", SleepKind.NAP))

            val merged = repo.mergeOverlapping("a").event()

            assertEquals(Instant.parse("2026-10-07T19:00:00Z"), merged.startedAt)
            assertEquals(Instant.parse("2026-10-08T05:40:00Z"), merged.endedAt)
            assertEquals(SleepKind.NIGHT, merged.sleepKind)
            assertEquals("Mine\nTheirs", merged.notes)
            assertTrue(db.eventDao().get("b")!!.deletedAt != null)
            assertTrue(db.eventDao().get("c")!!.deletedAt != null)
            // The sleep that did not overlap is left alone.
            assertNull(db.eventDao().get("d")!!.deletedAt)
            // Deletions are queued before the update, so the server never sees a wider overlap.
            val queued = queue()
            assertEquals(listOf("b" to "delete", "c" to "delete", "a" to "upsert"), queued.map { it.entityId to it.op })
            assertEquals(1, queued.last().baseVersion)
            assertEquals(
                setOf("ended_at", "sleep_kind", "notes"),
                queued.last().fields().keys,
            )
        }

    @Test
    fun `merging a sleep still going on keeps it open`() =
        runTest {
            val open = repo.startSleep(baby).event()
            val other =
                repo
                    .newEvent(baby, EventType.SLEEP)
                    .copy(
                        id = "other",
                        startedAt = open.startedAt.minus(Duration.ofMinutes(5)),
                        endedAt = open.startedAt.plus(Duration.ofMinutes(5)),
                        sleepKind = SleepKind.NAP,
                    ).toEntity()
            db.eventDao().upsert(other)

            val merged = repo.mergeOverlapping(open.id).event()

            assertEquals(open.startedAt.minus(Duration.ofMinutes(5)), merged.startedAt)
            assertNull(merged.endedAt)
            assertEquals(SaveResult.NotFound, repo.mergeOverlapping("missing"))
        }

    @Test
    fun `days follow the zone rules when the clocks change`() =
        runTest {
            val zone = ZoneId.of("Europe/Madrid")

            suspend fun bottlesOn(day: LocalDate): Int {
                val from = day.atStartOfDay(zone).toInstant()
                val to = day.plusDays(1).atStartOfDay(zone).toInstant()
                return repo.observeTouching(baby, from, to).first().size
            }

            suspend fun bottleAt(utc: String) {
                time.now = Instant.parse(utc)
                repo.logBottle(baby, 100)
            }
            // 25 October 2026 has 25 hours in Madrid: it runs from 22:00Z to 23:00Z.
            bottleAt("2026-10-24T22:00:00Z") // 00:00 on the 25th
            bottleAt("2026-10-25T00:30:00Z") // 02:30, first time
            bottleAt("2026-10-25T01:30:00Z") // 02:30, second time
            bottleAt("2026-10-25T22:30:00Z") // 23:30, still the 25th
            bottleAt("2026-10-25T23:00:00Z") // 00:00 on the 26th
            assertEquals(4, bottlesOn(LocalDate.of(2026, 10, 25)))
            assertEquals(1, bottlesOn(LocalDate.of(2026, 10, 26)))

            // 29 March 2026 has 23 hours: it runs from 23:00Z to 22:00Z.
            bottleAt("2026-03-28T23:00:00Z") // 00:00 on the 29th
            bottleAt("2026-03-29T21:59:00Z") // 23:59 on the 29th
            bottleAt("2026-03-29T22:00:00Z") // 00:00 on the 30th
            assertEquals(2, bottlesOn(LocalDate.of(2026, 3, 29)))
        }

    @Test
    fun `a baby is created locally and queued`() =
        runTest {
            val babies = BabyRepository(db, time) {}
            val created = babies.create(" Vera ", LocalDate.of(2026, 7, 1))

            assertEquals(listOf(created), babies.observeAll().first())
            assertEquals("Vera", created.name)
            val mutation = queue().single()
            assertEquals(listOf("baby", created.id, "upsert"), mutation.run { listOf(entity, entityId, op) })
            assertEquals(
                mapOf("name" to "Vera", "date_of_birth" to "2026-07-01"),
                mutation.fields().mapValues { it.value.jsonPrimitive.content },
            )
        }

    @Test
    fun `editing the baby queues only what changed`() =
        runTest {
            val babies = BabyRepository(db, time) {}
            val created = babies.create("Vera", LocalDate.of(2026, 7, 1))

            babies.update(created.copy(notes = " allergic to nothing so far "))
            babies.update(created.copy(notes = "allergic to nothing so far")) // no change
            babies.update(created.copy(name = "  ")) // a baby needs a name

            val stored = babies.observeAll().first().single()
            assertEquals("allergic to nothing so far", stored.notes)
            assertEquals("Vera", stored.name)
            val edits = queue().drop(1)
            assertEquals(1, edits.size)
            assertEquals(setOf("notes"), edits.single().fields().keys)
        }

    @Test
    fun `measurements are kept as a growth history, oldest first`() =
        runTest {
            fun weighing(
                day: String,
                grams: Int,
            ) = repo
                .newEvent(
                    baby,
                    EventType.MEASUREMENT,
                ).copy(startedAt = Instant.parse("${day}T09:00:00Z"), weightG = grams)
            repo.create(weighing("2026-10-15", 5500))
            repo.create(weighing("2026-10-01", 5200))
            repo.logBottle(baby, 120)

            assertEquals(listOf(5200, 5500), lookups.observeMeasurements(baby).first().map { it.weightG })
            assertEquals(
                SaveResult.Invalid(EventProblem.MEASUREMENT_OUT_OF_RANGE),
                repo.create(weighing("2026-10-20", 20)),
            )
        }

    @Test
    fun `switching sides ends the feed going on and starts the other side at the same moment`() =
        runTest {
            val left = repo.startBreastfeed(baby, BreastSide.LEFT).event()
            time.advance(Duration.ofMinutes(12))
            val right = repo.startBreastfeed(baby, BreastSide.RIGHT).event()
            val ended = db.eventDao().get(left.id)!!
            assertEquals(right.startedAt.toEpochMilli(), ended.endedAt)
            assertEquals(right.id, lookups.observeOpenBreastfeed(baby).first()?.id)

            time.advance(Duration.ofMinutes(8))
            val finished = repo.endBreastfeed(baby).event()
            assertEquals(Duration.ofMinutes(8), Duration.between(finished.startedAt, finished.endedAt))
            assertNull(lookups.observeOpenBreastfeed(baby).first())
            assertEquals(SaveResult.NotFound, repo.endBreastfeed(baby))

            // Two creations and the two ends, each with only its own fields.
            val queued = queue()
            assertEquals(4, queued.size)
            assertEquals("left", queued[0].fields()["breast_side"]?.jsonPrimitive?.content)
            assertEquals(setOf("ended_at"), queued[1].fields().keys)
        }

    @Test
    fun `names are offered most recent first, and the first time of each food is derived`() =
        runTest {
            suspend fun food(name: String) {
                repo.create(repo.newEvent(baby, EventType.FOOD).copy(name = name))
                time.advance(Duration.ofDays(1))
            }
            food("Banana")
            food("Pear")
            food("banana")
            val all = lookups.all(baby)
            assertEquals(listOf("banana", "Pear", "Banana"), lookups.observeNames(baby, EventType.FOOD).first())
            // "banana" is the same food as "Banana": only the first one is a first time.
            assertEquals(setOf(all[0].id, all[1].id), lookups.observeFirstFoods(baby).first())
        }

    @Test
    fun `the later types are validated like the server does`() =
        runTest {
            val temperature = repo.newEvent(baby, EventType.TEMPERATURE)
            assertEquals(
                SaveResult.Invalid(EventProblem.TEMPERATURE_OUT_OF_RANGE),
                repo.create(temperature.copy(temperatureC10 = 470)),
            )
            assertEquals(SaveResult.Invalid(EventProblem.MISSING_DETAILS), repo.create(temperature))
            assertEquals(
                SaveResult.Invalid(EventProblem.MISSING_DETAILS),
                repo.create(repo.newEvent(baby, EventType.VACCINE).copy(name = "  ")),
            )
            val medicine =
                repo
                    .create(
                        repo.newEvent(baby, EventType.MEDICATION).copy(name = " Vitamin D ", dose = ""),
                    ).event()
            // Trimmed, and an empty dose is no dose.
            assertEquals("Vitamin D", medicine.name)
            assertNull(medicine.dose)
            assertEquals(setOf("baby_id", "type", "started_at", "timezone", "name"), queue().last().fields().keys)
        }

    @Test
    fun `the NUL character, which the server cannot store, never leaves the phone`() =
        runTest {
            val saved = repo.create(repo.newEvent(baby, EventType.FOOD).copy(name = "Pe\u0000ar", notes = "a\u0000b"))
            assertEquals("Pear", (saved as SaveResult.Saved).event.name)
            assertEquals("ab", saved.event.notes)
            assertFalse(queue().last().fieldsJson!!.contains("u0000"))
        }

    @Test
    fun `an import adds new records once, queues them, and refuses what typing would refuse`() =
        runTest {
            fun row(
                type: EventType,
                start: String,
                end: String? = null,
            ) = Event("", "", type, Instant.parse(start), end?.let(Instant::parse), "Europe/Madrid")
            // Already on the phone: a bottle at 06:00 and a nap from 13:00 to 14:00.
            repo.create(
                repo
                    .newEvent(
                        baby,
                        EventType.BOTTLE,
                    ).copy(startedAt = Instant.parse("2026-10-08T06:00:00Z"), amountMl = 90),
            )
            repo.create(
                repo
                    .newEvent(baby, EventType.SLEEP)
                    .copy(
                        startedAt = Instant.parse("2026-10-08T13:00:00Z"),
                        endedAt = Instant.parse("2026-10-08T14:00:00Z"),
                    ),
            )
            val queued = queue().size
            syncRequests = 0
            val file =
                listOf(
                    // The same bottle, recorded on the other phone a few hundred milliseconds apart.
                    row(EventType.BOTTLE, "2026-10-08T06:00:00.400Z").copy(amountMl = 90),
                    row(EventType.BOTTLE, "2026-10-08T09:00:00Z").copy(amountMl = 120),
                    row(EventType.DIAPER, "2026-10-08T09:05:00Z").copy(diaperKind = DiaperKind.WET),
                    // Overlaps the nap already here.
                    row(EventType.SLEEP, "2026-10-08T13:30:00Z", "2026-10-08T15:00:00Z"),
                    // A bottle without an amount is not a valid record.
                    row(EventType.BOTTLE, "2026-10-08T16:00:00Z"),
                    // Twice in the same file.
                    row(EventType.DIAPER, "2026-10-08T18:00:00Z").copy(diaperKind = DiaperKind.DIRTY),
                    row(EventType.DIAPER, "2026-10-08T18:00:00Z").copy(diaperKind = DiaperKind.DIRTY),
                )

            val first = repo.import(baby, file)
            assertEquals(ImportResult(added = 3, duplicates = 2, refused = 2), first)
            val added =
                lookups.all(baby).filter {
                    it.startedAt.toString().startsWith("2026-10-08T09") ||
                        it.startedAt.toString().startsWith("2026-10-08T18")
                }
            assertEquals(3, added.size)
            assertTrue(added.all { it.babyId == baby && it.id.isNotEmpty() && it.version == 0 })
            assertEquals(3, added.map { it.id }.toSet().size)
            // Each new record is queued for the server, and one sync is requested.
            assertEquals(queued + 3, queue().size)
            assertEquals(1, syncRequests)

            // The same file again adds nothing.
            assertEquals(ImportResult(added = 0, duplicates = 5, refused = 2), repo.import(baby, file))
            assertEquals(queued + 3, queue().size)
            assertEquals(1, syncRequests)
        }
}

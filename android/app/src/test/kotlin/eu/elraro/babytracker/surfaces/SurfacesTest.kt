package eu.elraro.babytracker.surfaces

import android.Manifest
import android.app.AlarmManager
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.FakeTime
import eu.elraro.babytracker.R
import eu.elraro.babytracker.TestBackend
import eu.elraro.babytracker.data.repository.BabyRepository
import eu.elraro.babytracker.data.repository.EventLookups
import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.data.repository.SaveResult
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.selection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** The sleep notification, the reminders, the quick actions and the widget, on the real data layer. */
@RunWith(RobolectricTestRunner::class)
class SurfacesTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val backend = TestBackend()

    // 10:15 on 8 October 2026 in Madrid.
    private val time = FakeTime(now = Instant.parse("2026-10-08T08:15:00Z"))
    private val babies = BabyRepository(backend.database, time) {}
    private val events = EventRepository(backend.database, time) {}
    private val dir: File = Files.createTempDirectory("surfaces").toFile()
    private val storeScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val settings =
        SurfaceSettingsStore(
            PreferenceDataStoreFactory.create(scope = storeScope) { File(dir, "surfaces.preferences_pb") },
        )
    private val lookups = EventLookups(backend.database)
    private val source = SurfaceSource(backend.session, babies.selection(), events, lookups, settings, time)
    private val sleepNotification = SleepNotification(context, time)
    private val reminders = Reminders(context, time)
    private val widget = WidgetUpdater(context, time)
    private val surfaces = Surfaces(context, source, sleepNotification, reminders, widget, settings, time)
    private val actions = QuickActions(source, events, lookups, time)
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))

    @Before
    fun setUp() {
        shadowOf(context).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notifications.createChannels(context)
    }

    @After
    fun tearDown() {
        storeScope.cancel()
        dir.deleteRecursively()
        backend.close()
    }

    private suspend fun signedInWithBaby(): String {
        backend.signedIn()
        val baby = babies.create("Vera", LocalDate.of(2026, 7, 1))
        await { it.ready }
        return baby.id
    }

    private suspend fun await(predicate: (SurfaceState) -> Boolean): SurfaceState =
        withTimeout(AWAIT_TIMEOUT_MS) { source.state.first(predicate) }

    private fun posted(id: Int): Notification? = notifications.getNotification(id)

    @Test
    fun `while asleep a silent ongoing notification offers Woke up, which ends the sleep`() =
        runBlocking {
            val baby = signedInWithBaby()
            settings.setSleepNotification(true)
            events.startSleep(baby)
            sleepNotification.update(await { it.openSleep != null && it.settings.sleepNotification })

            val shown = requireNotNull(posted(Notifications.ID_SLEEP))
            assertTrue(shown.flags and Notification.FLAG_ONGOING_EVENT != 0)
            assertEquals(Notifications.CHANNEL_SLEEP, shown.channelId)
            assertEquals(context.getString(R.string.action_woke_up), shown.actions.single().title)

            time.advance(Duration.ofMinutes(50))
            assertTrue(actions.wake() is SaveResult.Saved)
            val awake = await { it.openSleep == null && it.lastSleep?.endedAt != null }
            assertEquals(time.now, awake.lastSleep!!.endedAt)
            sleepNotification.update(awake)
            assertNull(posted(Notifications.ID_SLEEP))
        }

    @Test
    fun `the notification stays off unless chosen`() =
        runBlocking {
            val baby = signedInWithBaby()
            events.startSleep(baby)
            sleepNotification.update(await { it.openSleep != null })
            assertNull(posted(Notifications.ID_SLEEP))
        }

    @Test
    fun `toggling starts and ends a sleep and does nothing without a baby`() =
        runBlocking {
            assertNull(actions.toggleSleep())
            signedInWithBaby()
            actions.toggleSleep()
            await { it.openSleep != null }
            time.advance(Duration.ofMinutes(30))
            actions.toggleSleep()
            await { it.openSleep == null && it.lastSleep?.endedAt == time.now }
            Unit
        }

    @Test
    fun `a bottle reminder is planned after the interval and shown only while still due`() =
        runBlocking {
            val baby = signedInWithBaby()
            settings.setBottleReminderMinutes(180)
            events.logBottle(baby, 120)
            await { it.lastBottle != null && it.settings.bottleReminderMinutes == 180 }
            surfaces.refreshNow()

            val alarms = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            assertEquals(listOf(time.now.plus(Duration.ofHours(3)).toEpochMilli()), alarms.map { it.triggerAtMs })

            time.advance(Duration.ofHours(3))
            val state = source.snapshot()
            assertTrue(ReminderPlan.stillDue(ReminderKind.BOTTLE, state, time.now, time.zone()))
            reminders.show(ReminderKind.BOTTLE, state)
            val shown = requireNotNull(posted(Notifications.ID_BOTTLE_REMINDER))
            assertEquals(Notifications.CHANNEL_REMINDERS, shown.channelId)

            // A new bottle takes the reminder away and plans the next one.
            events.logBottle(baby, 90)
            await { it.lastBottle?.amountMl == 90 }
            surfaces.refreshNow()
            assertNull(posted(Notifications.ID_BOTTLE_REMINDER))
        }

    @Test
    fun `a medicine reminder is shown at its time, Given records it with the last dose and withdraws it`() =
        runBlocking {
            val baby = signedInWithBaby()
            // Recorded yesterday with a dose; the reminder is at 11:00 (09:00Z), now is 10:15.
            time.advance(Duration.ofDays(-1))
            events.create(events.newEvent(baby, EventType.MEDICATION).copy(name = "Vitamin D", dose = "1 drop"))
            time.advance(Duration.ofDays(1))
            settings.updateMedicineReminders { listOf(MedicineReminder(baby, "vitamin d", 11 * 60)) }
            await { it.settings.medicineReminders.size == 1 && it.recentMedicines.size == 1 }
            surfaces.refreshNow()
            val alarms = shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms
            assertEquals(listOf(Instant.parse("2026-10-08T09:00:00Z").toEpochMilli()), alarms.map { it.triggerAtMs })

            time.advance(Duration.ofMinutes(45))
            val state = source.snapshot()
            assertTrue(ReminderPlan.stillDue(ReminderKind.MEDICINE, state, time.now, time.zone()))
            reminders.show(ReminderKind.MEDICINE, state, 0)
            assertNotNull(posted(Notifications.ID_MEDICINE_REMINDER))

            actions.medicineGiven(0)
            val after = await { it.recentMedicines.size == 2 }
            assertEquals("1 drop", after.recentMedicines.last().dose)
            surfaces.refreshNow()
            assertNull(posted(Notifications.ID_MEDICINE_REMINDER))
            // Tomorrow's alarm, and a second tap records nothing more.
            assertEquals(
                listOf(Instant.parse("2026-10-09T09:00:00Z").toEpochMilli()),
                shadowOf(context.getSystemService(AlarmManager::class.java)).scheduledAlarms.map { it.triggerAtMs },
            )
            assertNull(actions.medicineGiven(0))
        }

    @Test
    fun `a reminder for the baby not shown still rings, names that baby, and only its dose withdraws it`() =
        runBlocking {
            val vera = signedInWithBaby()
            val ada = babies.create("Ada", LocalDate.of(2026, 7, 2)).id
            settings.updateMedicineReminders { listOf(MedicineReminder(ada, "Vitamin D", 11 * 60)) }
            // Vera, the oldest, is shown; her dose does not count for Ada.
            events.create(events.newEvent(vera, EventType.MEDICATION).copy(name = "Vitamin D"))
            time.advance(Duration.ofMinutes(45))
            val state =
                await { it.babyId == vera && it.babyNames.size == 2 && it.settings.medicineReminders.size == 1 }
            assertTrue(state.recentMedicines.isEmpty())
            assertTrue(ReminderPlan.stillDue(ReminderKind.MEDICINE, state, time.now, time.zone()))
            reminders.show(ReminderKind.MEDICINE, state, 0)
            val title = posted(Notifications.ID_MEDICINE_REMINDER)?.extras?.getCharSequence(Notification.EXTRA_TITLE)
            assertEquals("Medicine for Ada: Vitamin D", title.toString())

            actions.medicineGiven(0)
            val after = await { it.recentMedicines.size == 1 }
            assertEquals(ada, after.recentMedicines.single().babyId)
            assertFalse(ReminderPlan.stillDue(ReminderKind.MEDICINE, after, time.now, time.zone()))
        }

    @Test
    fun `signing out turns everything off for the next account, an expired session does not`() =
        runBlocking {
            signedInWithBaby()
            settings.setSleepNotification(true)
            settings.setBottleReminderMinutes(120)
            await { it.settings.anyNotification }

            backend.session.expire()
            surfaces.refreshNow()
            assertEquals(120, settings.settings.first().bottleReminderMinutes)

            backend.session.signOut()
            await { it.signedOut }
            surfaces.refreshNow()
            assertEquals(SurfaceSettings(), settings.settings.first())
        }

    @Test
    fun `the widget shows the latest records, and asks to open the app before there is a baby`() =
        runBlocking {
            assertEquals(context.getString(R.string.widget_open_app), widgetText(source.snapshot(), R.id.widget_bottle))

            val baby = signedInWithBaby()
            events.logBottle(baby, 150)
            events.startSleep(baby)
            val state = await { it.lastBottle != null && it.openSleep != null }
            // 10:15 in Madrid; the clock format depends on the device setting.
            val at = AppText.formatters(context, time.zone).time(time.now)
            assertEquals(context.getString(R.string.widget_bottle, at, 150), widgetText(state, R.id.widget_bottle))
            assertEquals(context.getString(R.string.card_no_diaper), widgetText(state, R.id.widget_diaper))
            assertEquals(context.getString(R.string.sleep_sleeping_since, at), widgetText(state, R.id.widget_sleep))
            assertEquals(context.getString(R.string.action_wake), widgetText(state, R.id.widget_action_sleep))
        }

    private fun widgetText(
        state: SurfaceState,
        id: Int,
    ): String =
        widget
            .views(state)
            .apply(context, FrameLayout(context))
            .findViewById<TextView>(id)
            .text
            .toString()

    private companion object {
        const val AWAIT_TIMEOUT_MS = 5_000L
    }
}

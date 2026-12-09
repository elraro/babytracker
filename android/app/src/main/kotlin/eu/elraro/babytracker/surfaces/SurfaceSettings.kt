package eu.elraro.babytracker.surfaces

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

/** A daily reminder to give a medicine, e.g. vitamin D, unless it was already recorded that day. */
@Serializable
data class MedicineReminder(
    val babyId: String,
    /** Matched against recorded medicines without case or surrounding spaces. */
    val name: String,
    /** Local time of day, in minutes after midnight in the phone's current zone. */
    val minuteOfDay: Int,
)

/** What this phone shows outside the app. Everything is off until the user turns it on. */
data class SurfaceSettings(
    /** A notification while a sleep is in progress, with a "woke up" button. */
    val sleepNotification: Boolean = false,
    /** Minutes after the last bottle to remind; 0 = off. */
    val bottleReminderMinutes: Int = 0,
    /** A reminder when the estimated next sleep window opens. */
    val sleepReminder: Boolean = false,
    val medicineReminders: List<MedicineReminder> = emptyList(),
) {
    val anyNotification: Boolean
        get() = sleepNotification || bottleReminderMinutes > 0 || sleepReminder || medicineReminders.isNotEmpty()

    companion object {
        /** The bottle reminder intervals offered, in minutes. */
        val BOTTLE_INTERVALS = listOf(120, 150, 180, 210, 240)

        /** Each has its own alarm and notification slot. */
        const val MAX_MEDICINE_REMINDERS = 5
    }
}

/** Per-phone settings, stored in their own DataStore file (not synced: each parent chooses). */
@Singleton
class SurfaceSettingsStore(
    private val store: DataStore<Preferences>,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(FILE) })

    val settings: Flow<SurfaceSettings> =
        store.data.map {
            SurfaceSettings(
                sleepNotification = it[SLEEP_NOTIFICATION] ?: false,
                bottleReminderMinutes = it[BOTTLE_MINUTES] ?: 0,
                sleepReminder = it[SLEEP_REMINDER] ?: false,
                medicineReminders = decode(it[MEDICINE_REMINDERS]),
            )
        }

    /** Read, change and write in one step, so that two quick taps do not lose one another. */
    suspend fun updateMedicineReminders(change: (List<MedicineReminder>) -> List<MedicineReminder>) {
        store.edit {
            val kept = change(decode(it[MEDICINE_REMINDERS])).take(SurfaceSettings.MAX_MEDICINE_REMINDERS)
            it[MEDICINE_REMINDERS] = json.encodeToString(LIST, kept)
        }
    }

    suspend fun setSleepNotification(on: Boolean) {
        store.edit { it[SLEEP_NOTIFICATION] = on }
    }

    suspend fun setBottleReminderMinutes(minutes: Int) {
        store.edit { it[BOTTLE_MINUTES] = minutes.coerceAtLeast(0) }
    }

    suspend fun setSleepReminder(on: Boolean) {
        store.edit { it[SLEEP_REMINDER] = on }
    }

    /** Signing out turns everything off, so a new account starts from the defaults. */
    suspend fun clear() {
        store.edit { it.clear() }
    }

    private companion object {
        const val FILE = "surfaces"
        val SLEEP_NOTIFICATION = booleanPreferencesKey("sleep_notification")
        val BOTTLE_MINUTES = intPreferencesKey("bottle_reminder_minutes")
        val SLEEP_REMINDER = booleanPreferencesKey("sleep_reminder")
        val MEDICINE_REMINDERS = stringPreferencesKey("medicine_reminders")
        val LIST = ListSerializer(MedicineReminder.serializer())
        val json = Json { ignoreUnknownKeys = true }

        /** A value this version cannot read counts as no reminders rather than failing. */
        fun decode(value: String?): List<MedicineReminder> =
            value?.let { runCatching { json.decodeFromString(LIST, it) }.getOrNull() }.orEmpty()
    }
}

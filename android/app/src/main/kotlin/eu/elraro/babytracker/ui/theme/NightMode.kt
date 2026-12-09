package eu.elraro.babytracker.ui.theme

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/** Very dark, warm colours for using the app in a dark room without a glare. */
enum class NightMode {
    OFF,

    /** From [NIGHT_FROM] to [NIGHT_UNTIL], local time. */
    AUTO,
    ON,
    ;

    /** Whether the night colours are on at [now] in [zone]. */
    fun active(
        now: Instant,
        zone: ZoneId,
    ): Boolean =
        when (this) {
            OFF -> false
            ON -> true
            AUTO -> {
                val time = now.atZone(zone).toLocalTime()
                !time.isBefore(NIGHT_FROM) || time.isBefore(NIGHT_UNTIL)
            }
        }

    companion object {
        val NIGHT_FROM: LocalTime = LocalTime.of(21, 0)
        val NIGHT_UNTIL: LocalTime = LocalTime.of(7, 0)
    }
}

/** This phone's display and lock choices; not synced and kept on sign-out, like the language. */
@Singleton
class DisplaySettingsStore(
    private val store: DataStore<Preferences>,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
    ) : this(PreferenceDataStoreFactory.create { context.preferencesDataStoreFile(FILE) })

    val nightMode: Flow<NightMode> =
        store.data.map { prefs -> NightMode.entries.firstOrNull { it.name == prefs[NIGHT_MODE] } ?: NightMode.OFF }

    suspend fun setNightMode(mode: NightMode) {
        store.edit { it[NIGHT_MODE] = mode.name }
    }

    /** Whether opening the app asks for the fingerprint or the phone's screen lock. Off by default. */
    val appLock: Flow<Boolean> = store.data.map { it[APP_LOCK] ?: false }

    suspend fun setAppLock(on: Boolean) {
        store.edit { it[APP_LOCK] = on }
    }

    private companion object {
        const val FILE = "display"
        val NIGHT_MODE = stringPreferencesKey("night_mode")
        val APP_LOCK = booleanPreferencesKey("app_lock")
    }
}

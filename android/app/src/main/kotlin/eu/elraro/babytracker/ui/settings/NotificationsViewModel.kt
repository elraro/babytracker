package eu.elraro.babytracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.surfaces.SurfaceSettings
import eu.elraro.babytracker.surfaces.SurfaceSettingsStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Callbacks of [NotificationsSection]. */
class NotificationActions(
    val onSleepNotification: (Boolean) -> Unit,
    val onBottleReminder: (Int) -> Unit,
    val onSleepReminder: (Boolean) -> Unit,
)

/** This phone's notification and reminder choices (not synced: each parent chooses). */
@HiltViewModel
class NotificationsViewModel
    @Inject
    constructor(
        private val store: SurfaceSettingsStore,
    ) : ViewModel() {
        val settings: StateFlow<SurfaceSettings> =
            store.settings.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), SurfaceSettings())

        fun setSleepNotification(on: Boolean) {
            viewModelScope.launch { store.setSleepNotification(on) }
        }

        fun setBottleReminderMinutes(minutes: Int) {
            viewModelScope.launch { store.setBottleReminderMinutes(minutes) }
        }

        fun setSleepReminder(on: Boolean) {
            viewModelScope.launch { store.setSleepReminder(on) }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }

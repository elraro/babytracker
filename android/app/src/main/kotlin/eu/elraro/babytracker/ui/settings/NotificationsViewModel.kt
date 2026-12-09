package eu.elraro.babytracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.data.repository.BabySelection
import eu.elraro.babytracker.data.repository.EventLookups
import eu.elraro.babytracker.data.repository.namesWhenSeveral
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.MAX_NAME_LENGTH
import eu.elraro.babytracker.surfaces.MedicineReminder
import eu.elraro.babytracker.surfaces.SurfaceSettings
import eu.elraro.babytracker.surfaces.SurfaceSettingsStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Callbacks of [NotificationsSection]. */
class NotificationActions(
    val onSleepNotification: (Boolean) -> Unit,
    val onBottleReminder: (Int) -> Unit,
    val onSleepReminder: (Boolean) -> Unit,
    val onAddMedicine: (name: String, minuteOfDay: Int) -> Unit = { _, _ -> },
    val onRemoveMedicine: (index: Int) -> Unit = {},
)

/** The baby the medicine reminders are for and the medicine names recorded for it, latest first. */
data class MedicineChoices(
    val babyId: String? = null,
    val names: List<String> = emptyList(),
    /** Each baby's name by ID when the family has more than one, so a reminder says whose it is. */
    val babyNames: Map<String, String> = emptyMap(),
)

/** This phone's notification and reminder choices (not synced: each parent chooses). */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class NotificationsViewModel
    @Inject
    constructor(
        private val store: SurfaceSettingsStore,
        selection: BabySelection,
        lookups: EventLookups,
    ) : ViewModel() {
        val medicines: StateFlow<MedicineChoices> =
            selection.baby
                .map { it?.id }
                .distinctUntilChanged()
                .flatMapLatest { baby ->
                    if (baby == null) {
                        flowOf(MedicineChoices())
                    } else {
                        lookups.observeNames(baby, EventType.MEDICATION).map { MedicineChoices(baby, it) }
                    }
                }.combine(selection.all) { choices, babies ->
                    choices.copy(babyNames = namesWhenSeveral(babies))
                }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), MedicineChoices())

        fun addMedicineReminder(
            name: String,
            minuteOfDay: Int,
        ) {
            val baby = medicines.value.babyId ?: return
            val trimmed = name.trim().takeIf { it.isNotEmpty() } ?: return
            viewModelScope.launch {
                store.updateMedicineReminders {
                    it +
                        MedicineReminder(
                            baby,
                            trimmed.take(MAX_NAME_LENGTH),
                            minuteOfDay,
                        )
                }
            }
        }

        fun removeMedicineReminder(index: Int) {
            viewModelScope.launch { store.updateMedicineReminders { it.filterIndexed { i, _ -> i != index } } }
        }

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

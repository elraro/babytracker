package eu.elraro.babytracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.ui.theme.DisplaySettingsStore
import eu.elraro.babytracker.ui.theme.NightMode
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** This phone's display choices. */
@HiltViewModel
class DisplayViewModel
    @Inject
    constructor(
        private val store: DisplaySettingsStore,
    ) : ViewModel() {
        val nightMode: StateFlow<NightMode> =
            store.nightMode.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), NightMode.OFF)

        fun setNightMode(mode: NightMode) {
            viewModelScope.launch { store.setNightMode(mode) }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }

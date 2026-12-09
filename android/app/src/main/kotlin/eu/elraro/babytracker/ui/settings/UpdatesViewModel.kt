package eu.elraro.babytracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.data.update.UpdateScheduler
import eu.elraro.babytracker.data.update.UpdateState
import eu.elraro.babytracker.data.update.UpdateStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** The optional check for a newer published release. */
@HiltViewModel
class UpdatesViewModel
    @Inject
    constructor(
        private val store: UpdateStore,
        private val scheduler: UpdateScheduler,
    ) : ViewModel() {
        val state: StateFlow<UpdateState> =
            store.state.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), UpdateState())

        fun setEnabled(on: Boolean) {
            viewModelScope.launch {
                store.setEnabled(on)
                if (on) {
                    scheduler.enable()
                    scheduler.checkNow()
                } else {
                    scheduler.disable()
                }
            }
        }

        fun checkNow() = scheduler.checkNow()

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }

package eu.elraro.babytracker.ui.today

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.data.repository.BabyRepository
import eu.elraro.babytracker.data.repository.BabySelection
import eu.elraro.babytracker.domain.Baby
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

/** The family's babies on Today: the switcher, and adding the first one. */
@HiltViewModel
class BabiesViewModel
    @Inject
    constructor(
        private val babies: BabyRepository,
        private val selection: BabySelection,
    ) : ViewModel() {
        /** Every baby of the family, for the switcher shown when there is more than one. */
        val all: StateFlow<List<Baby>> =
            selection.all.stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), emptyList())

        fun select(id: String) {
            viewModelScope.launch { selection.select(id) }
        }

        /** Adds a baby and shows it on this phone. */
        fun create(
            name: String,
            dateOfBirth: LocalDate,
        ) {
            viewModelScope.launch { selection.select(babies.create(name, dateOfBirth).id) }
        }

        private companion object {
            const val STOP_TIMEOUT_MS = 5_000L
        }
    }

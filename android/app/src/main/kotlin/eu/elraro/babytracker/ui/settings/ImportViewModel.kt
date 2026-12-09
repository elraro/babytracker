package eu.elraro.babytracker.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.data.repository.BabyRepository
import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.domain.EventsCsvReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

sealed interface ImportUiState {
    data object Idle : ImportUiState

    data object Working : ImportUiState

    /** [unusable] counts rows that could not be read plus records refused as invalid or overlapping. */
    data class Done(
        val added: Int,
        val duplicates: Int,
        val unusable: Int,
    ) : ImportUiState

    /** The file could not be opened, was too large, or is not an export of this app. */
    data object NotAnExport : ImportUiState

    data object Failed : ImportUiState
}

/** Adds the records of a CSV exported by this app (from either phone) to the baby. */
@HiltViewModel
class ImportViewModel
    @Inject
    constructor(
        private val babies: BabyRepository,
        private val events: EventRepository,
    ) : ViewModel() {
        private val _state = MutableStateFlow<ImportUiState>(ImportUiState.Idle)
        val state: StateFlow<ImportUiState> = _state.asStateFlow()

        fun starting() {
            _state.value = ImportUiState.Working
        }

        fun failed() {
            _state.value = ImportUiState.Failed
        }

        /** [text] is the file's content, or null if it was too large to be an export. */
        fun import(text: String?) {
            viewModelScope.launch {
                val baby = babies.observeAll().first().firstOrNull()
                val parsed = text?.let { withContext(Dispatchers.Default) { EventsCsvReader.read(it) } }
                _state.value =
                    when {
                        baby == null -> ImportUiState.Failed
                        parsed == null || parsed.events.isEmpty() && parsed.unreadable == 0 ->
                            ImportUiState.NotAnExport
                        else -> {
                            val result = events.import(baby.id, parsed.events)
                            ImportUiState.Done(result.added, result.duplicates, result.refused + parsed.unreadable)
                        }
                    }
            }
        }
    }

package eu.elraro.babytracker.ui.stats

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import eu.elraro.babytracker.R
import eu.elraro.babytracker.data.local.GrowthTables
import eu.elraro.babytracker.data.remote.AiStatusDto
import eu.elraro.babytracker.data.remote.AnalysisDto
import eu.elraro.babytracker.data.remote.ApiError
import eu.elraro.babytracker.data.remote.ApiResult
import eu.elraro.babytracker.data.repository.AiRepository
import eu.elraro.babytracker.data.repository.BabyRepository
import eu.elraro.babytracker.data.repository.EventLookups
import eu.elraro.babytracker.data.repository.EventRepository
import eu.elraro.babytracker.domain.Baby
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.GrowthCurve
import eu.elraro.babytracker.domain.GrowthCurves
import eu.elraro.babytracker.domain.GrowthMeasure
import eu.elraro.babytracker.domain.GrowthPercentiles
import eu.elraro.babytracker.domain.TimeSource
import eu.elraro.babytracker.stats.BacktestInput
import eu.elraro.babytracker.stats.BacktestOutput
import eu.elraro.babytracker.stats.NextSleep
import eu.elraro.babytracker.stats.NextSleepBacktest
import eu.elraro.babytracker.stats.Stats
import eu.elraro.babytracker.stats.StatsInput
import eu.elraro.babytracker.stats.StatsOutput
import eu.elraro.babytracker.ui.common.messageRes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import javax.inject.Inject

data class StatsUiState(
    val loading: Boolean = true,
    val days: Int = StatsViewModel.RANGES.first(),
    /** null when there is no baby yet or nothing has been recorded in the range. */
    val stats: StatsOutput? = null,
    val babyId: String? = null,
    /** Every measurement ever recorded, oldest first; independent of the selected range. */
    val growth: List<Event> = emptyList(),
    /** How the next-sleep estimate did over the range; null without sleep records. */
    val backtest: BacktestOutput? = null,
    /** WHO percentile of the latest weight, length and head; empty until the baby's sex is set. */
    val percentiles: Map<GrowthMeasure, Double> = emptyMap(),
    /** The WHO curves around each kind of measurement; empty until the baby's sex is set. */
    val curves: Map<GrowthMeasure, GrowthCurve> = emptyMap(),
    /** Whether the baby's sex is missing, so percentiles cannot be shown. */
    val sexMissing: Boolean = false,
    /** The baby the figures are about (the report needs the date of birth and sex). */
    val baby: Baby? = null,
    /** Every vaccine and milestone recorded, oldest first, for the report; independent of the range. */
    val vaccines: List<Event> = emptyList(),
    val milestones: List<Event> = emptyList(),
)

/** The optional AI explanation shown under the statistics. */
data class AiUiState(
    /** null until the server has answered; the card stays hidden while unknown or not configured. */
    val status: AiStatusDto? = null,
    val kind: String = StatsViewModel.AI_KINDS.first(),
    val working: Boolean = false,
    val analysis: AnalysisDto? = null,
    @param:StringRes val error: Int? = null,
)

/**
 * Statistics are computed on the phone from the local database, so they work offline and
 * always include what has just been recorded (docs/ARCHITECTURE.md, decision D1).
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class StatsViewModel
    @Inject
    constructor(
        babies: BabyRepository,
        private val events: EventRepository,
        private val time: TimeSource,
        private val aiRepository: AiRepository,
        private val growthTables: GrowthTables,
        private val lookups: EventLookups,
    ) : ViewModel() {
        private val days = MutableStateFlow(RANGES.first())

        private val _ai = MutableStateFlow(AiUiState())
        val ai: StateFlow<AiUiState> = _ai.asStateFlow()

        /** Asks the server whether AI is available and switched on. Silent when offline. */
        fun refreshAiStatus() {
            viewModelScope.launch {
                val result = aiRepository.status()
                if (result is ApiResult.Ok) _ai.update { it.copy(status = result.value) }
            }
        }

        fun setAiKind(kind: String) {
            if (kind in AI_KINDS) _ai.update { it.copy(kind = kind, analysis = null, error = null) }
        }

        /** Requests an explanation of the statistics on screen, written in [locale] ("en" or "es"). */
        fun explain(locale: String) {
            val babyId = state.value.babyId ?: return
            val request = _ai.value
            if (request.working || state.value.days !in AI_RANGES) return
            _ai.update { it.copy(working = true, error = null, analysis = null) }
            viewModelScope.launch {
                val result = aiRepository.analyze(babyId, request.kind, state.value.days, locale)
                _ai.update {
                    when (result) {
                        is ApiResult.Ok -> it.copy(working = false, analysis = result.value)
                        is ApiResult.Failure -> it.copy(working = false, error = aiError(result.error))
                    }
                }
                // The remaining allowance changed, and consent may have been withdrawn elsewhere.
                refreshAiStatus()
            }
        }

        @StringRes
        private fun aiError(error: ApiError): Int =
            if (error is ApiError.Server &&
                error.code == "rate_limited"
            ) {
                R.string.error_ai_limit
            } else {
                error.messageRes()
            }

        val state: StateFlow<StatsUiState> =
            combine(babies.observeAll().map { it.firstOrNull() }, days) { baby, days -> baby to days }
                .flatMapLatest { (baby, days) ->
                    if (baby == null) return@flatMapLatest flowOf(StatsUiState(loading = false, days = days))
                    val babyId = baby.id
                    val zone = time.zone()
                    val today = time.now().atZone(zone).toLocalDate()
                    val from = today.minusDays(days - 1L).atStartOfDay(zone).toInstant()
                    val to = today.plusDays(1).atStartOfDay(zone).toInstant()
                    combine(
                        events.observeForStats(baby.id, from.minus(LOOKBACK), to),
                        lookups.observeMeasurements(baby.id),
                        // The first replays of the backtest look 30 days further back.
                        events.observeForStats(baby.id, from.minus(BACKTEST_HISTORY), to),
                        combine(
                            lookups.observeSince(baby.id, EventType.VACCINE, Instant.EPOCH),
                            lookups.observeSince(baby.id, EventType.MILESTONE, Instant.EPOCH),
                            ::Pair,
                        ),
                    ) { rows, growth, history, (vaccines, milestones) ->
                        // Only what the statistics count: measurements, notes, medicines and the
                        // like alone are not "statistics".
                        val tracked = rows.filter { it.type in STAT_TYPES }
                        val stats =
                            if (tracked.isEmpty()) {
                                null
                            } else {
                                Stats.compute(StatsInput(zone.id, today.toString(), days, time.now(), rows))
                            }
                        val sleeps = history.filter { it.type == EventType.SLEEP.wire }
                        val backtest =
                            if (sleeps.isEmpty()) {
                                null
                            } else {
                                NextSleepBacktest.run(BacktestInput(zone.id, time.now(), days, sleeps))
                            }
                        StatsUiState(
                            loading = false,
                            days = days,
                            stats = stats,
                            babyId = babyId,
                            growth = growth,
                            backtest = backtest,
                            percentiles = GrowthPercentiles.latest(growthTables.reference, baby, growth),
                            curves =
                                GrowthMeasure.entries
                                    .mapNotNull { m ->
                                        GrowthCurves.of(growthTables.reference, baby, growth, m)?.let {
                                            m to
                                                it
                                        }
                                    }.toMap(),
                            sexMissing = baby.sex == null,
                            baby = baby,
                            vaccines = vaccines,
                            milestones = milestones,
                        )
                    }
                }.flowOn(Dispatchers.Default)
                .stateIn(viewModelScope, SharingStarted.WhileSubscribed(STOP_TIMEOUT_MS), StatsUiState())

        fun setRange(days: Int) {
            if (days !in RANGES) return
            this.days.value = days
            // An explanation belongs to the range it was written for.
            _ai.update { it.copy(analysis = null, error = null) }
        }

        companion object {
            val RANGES = listOf(7, 14, 30, 90)

            /** The ranges the server explains (docs/API.md, `POST /ai/analyses`). */
            val AI_RANGES = setOf(7, 14, 30)
            val AI_KINDS = listOf("overview", "sleep", "feeding")
            private val STAT_TYPES =
                listOf(
                    EventType.BOTTLE,
                    EventType.BREASTFEED,
                    EventType.DIAPER,
                    EventType.SLEEP,
                ).map { it.wire }.toSet()
            private const val STOP_TIMEOUT_MS = 5_000L

            // Sleep and wake windows that straddle the first day need the events before it.
            private val LOOKBACK: Duration = Duration.ofHours(48)
            private val BACKTEST_HISTORY: Duration = Duration.ofDays(NextSleep.LOOKBACK_DAYS + 3L)
        }
    }

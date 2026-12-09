package eu.elraro.babytracker.surfaces

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.domain.TimeSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps everything the app shows outside its screens up to date: the sleep notification,
 * the reminders, the widget, the Quick Settings tile and the launcher shortcuts.
 *
 * It follows Room for as long as the process lives, so it sees this phone's changes and
 * the other parent's (applied by sync) alike. The process starts for the app, for the
 * periodic sync, for a widget or notification button and after a restart, so whatever is
 * shown is refreshed at least as often as the data can change on this phone.
 */
@OptIn(FlowPreview::class)
@Singleton
class Surfaces
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val source: SurfaceSource,
        private val sleepNotification: SleepNotification,
        private val reminders: Reminders,
        private val widget: WidgetUpdater,
        private val settings: SurfaceSettingsStore,
        private val time: TimeSource,
    ) {
        fun start(scope: CoroutineScope) {
            Notifications.createChannels(context)
            Shortcuts.publish(context)
            scope.launch {
                // Several rows change together (a merge, a page of sync): show the result once.
                source.state.debounce(DEBOUNCE_MS).collectLatest(::apply)
            }
        }

        suspend fun refreshNow() = apply(source.snapshot())

        private suspend fun apply(state: SurfaceState) {
            // Signed out (not merely expired): the next account on this phone starts with everything off.
            if (state.signedOut && state.settings != SurfaceSettings()) settings.clear()
            sleepNotification.update(state)
            reminders.schedule(ReminderPlan.plan(state, time.now(), time.zone()))
            reminders.withdraw(state)
            widget.update(state)
            SleepTileService.requestUpdate(context)
        }

        private companion object {
            const val DEBOUNCE_MS = 300L
        }
    }

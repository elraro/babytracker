package eu.elraro.babytracker.surfaces

import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a launcher shortcut or a widget button asks the app to open. */
enum class QuickLaunch(
    val action: String,
) {
    BOTTLE("eu.elraro.babytracker.action.BOTTLE"),
    DIAPER("eu.elraro.babytracker.action.DIAPER"),
    SLEEP("eu.elraro.babytracker.action.SLEEP"),
    ;

    companion object {
        fun of(intent: Intent?): QuickLaunch? = entries.firstOrNull { it.action == intent?.action }
    }
}

/**
 * The request the activity received, until Today handles it. Process-wide on purpose: the
 * activity sets it and the screen, wherever it is in the navigation, reads it.
 */
object LaunchRequests {
    private val pending = MutableStateFlow<QuickLaunch?>(null)
    val request: StateFlow<QuickLaunch?> = pending.asStateFlow()

    fun post(launch: QuickLaunch) {
        pending.value = launch
    }

    fun consume(launch: QuickLaunch) {
        pending.compareAndSet(launch, null)
    }
}

package eu.elraro.babytracker

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import eu.elraro.babytracker.domain.TimeSource
import eu.elraro.babytracker.surfaces.LaunchRequests
import eu.elraro.babytracker.surfaces.QuickLaunch
import eu.elraro.babytracker.surfaces.Shortcuts
import eu.elraro.babytracker.ui.AppRoot
import eu.elraro.babytracker.ui.theme.BabyTrackerTheme
import eu.elraro.babytracker.ui.theme.DisplaySettingsStore
import eu.elraro.babytracker.ui.theme.NightMode
import kotlinx.coroutines.delay
import javax.inject.Inject

// AppCompatActivity (not ComponentActivity) is what makes the per-app language work
// on Android 12 and older.
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    @Inject lateinit var display: DisplaySettingsStore

    @Inject lateinit var time: TimeSource

    /** Whether the night colours are on; with [NightMode.AUTO], checked again every minute. */
    @Composable
    private fun rememberNight(mode: NightMode): Boolean {
        val active by produceState(mode.active(time.now(), time.zone()), mode) {
            while (true) {
                value = mode.active(time.now(), time.zone())
                if (mode != NightMode.AUTO) break
                delay(RECHECK_MS)
            }
        }
        return active
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation, language) must not repeat the shortcut's action.
        if (savedInstanceState == null) handle(intent)
        setContent {
            val mode by display.nightMode.collectAsStateWithLifecycle(NightMode.OFF)
            val night = rememberNight(mode)
            // Black behind the system bars at night: their icons must be light.
            LaunchedEffect(night) {
                if (night) {
                    val dark = SystemBarStyle.dark(Color.TRANSPARENT)
                    enableEdgeToEdge(statusBarStyle = dark, navigationBarStyle = dark)
                } else {
                    enableEdgeToEdge()
                }
            }
            BabyTrackerTheme(night = night) {
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    private companion object {
        const val RECHECK_MS = 60_000L
    }

    /** A launcher shortcut or a widget button: Today opens the matching action. */
    private fun handle(intent: Intent?) {
        val launch = QuickLaunch.of(intent) ?: return
        LaunchRequests.post(launch)
        // Lets the launcher rank the shortcuts by use.
        ShortcutManagerCompat.reportShortcutUsed(this, Shortcuts.id(launch))
    }
}

package eu.elraro.babytracker

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.pm.ShortcutManagerCompat
import dagger.hilt.android.AndroidEntryPoint
import eu.elraro.babytracker.surfaces.LaunchRequests
import eu.elraro.babytracker.surfaces.QuickLaunch
import eu.elraro.babytracker.surfaces.Shortcuts
import eu.elraro.babytracker.ui.AppRoot
import eu.elraro.babytracker.ui.theme.BabyTrackerTheme

// AppCompatActivity (not ComponentActivity) is what makes the per-app language work
// on Android 12 and older.
@AndroidEntryPoint
class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // A recreated activity (rotation, language) must not repeat the shortcut's action.
        if (savedInstanceState == null) handle(intent)
        setContent {
            BabyTrackerTheme {
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    /** A launcher shortcut or a widget button: Today opens the matching action. */
    private fun handle(intent: Intent?) {
        val launch = QuickLaunch.of(intent) ?: return
        LaunchRequests.post(launch)
        // Lets the launcher rank the shortcuts by use.
        ShortcutManagerCompat.reportShortcutUsed(this, Shortcuts.id(launch))
    }
}

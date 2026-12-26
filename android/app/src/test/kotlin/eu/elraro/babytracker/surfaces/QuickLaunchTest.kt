package eu.elraro.babytracker.surfaces

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.content.pm.ShortcutManagerCompat
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Shortcuts and widget buttons work; the same action sent by another app does nothing. */
@RunWith(RobolectricTestRunner::class)
class QuickLaunchTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()

    @Test
    fun `an action is accepted only through the entrance that is closed to other apps`() {
        for (launch in QuickLaunch.entries) {
            val own = launch.intent(context)
            assertEquals(launch, QuickLaunch.of(own))
            val entrance = context.packageManager.getActivityInfo(own.component!!, PackageManager.MATCH_ALL)
            assertFalse(entrance.exported)
            assertEquals(MainActivity::class.java.name, entrance.targetActivity)

            // MainActivity has to be exported for the launcher, so any app can send it this.
            assertNull(QuickLaunch.of(Intent(context, MainActivity::class.java).setAction(launch.action)))
            assertNull(QuickLaunch.of(Intent(launch.action)))
        }
        assertNull(QuickLaunch.of(null))
        assertNull(QuickLaunch.of(QuickLaunch.SLEEP.intent(context).setAction(Intent.ACTION_MAIN)))
    }

    @Test
    fun `the launcher shortcuts go through it`() {
        Shortcuts.publish(context)
        val shortcuts = ShortcutManagerCompat.getDynamicShortcuts(context)
        assertEquals(QuickLaunch.entries.map(Shortcuts::id).toSet(), shortcuts.map { it.id }.toSet())
        assertTrue(shortcuts.all { QuickLaunch.of(it.intent)?.let(Shortcuts::id) == it.id })
    }
}

package eu.elraro.babytracker.ui.lock

import android.app.Activity
import android.view.WindowManager
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class RecentsTest {
    private val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
    private val secure get() = activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0

    @Test
    @Config(sdk = [32])
    fun `on Android 12 the lock forbids screenshots, and turning it off allows them again`() {
        activity.keepOutOfRecents(true)
        assertEquals(true, secure)
        activity.keepOutOfRecents(false)
        assertEquals(false, secure)
    }

    @Test
    fun `later versions leave screenshots alone`() {
        activity.keepOutOfRecents(true)
        assertEquals(false, secure)
    }
}

package eu.elraro.babytracker.ui.theme

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.Instant
import java.time.ZoneId

class NightModeTest {
    private val madrid = ZoneId.of("Europe/Madrid")

    // Madrid is UTC+2 on 8 October 2026.
    private fun local(time: String) = Instant.parse("2026-10-08T${time}Z").minusSeconds(2 * 3600)

    @Test
    fun `automatic night runs from 21 00 to 07 00 local time`() {
        assertFalse(NightMode.AUTO.active(local("20:59:59"), madrid))
        assertTrue(NightMode.AUTO.active(local("21:00:00"), madrid))
        assertTrue(NightMode.AUTO.active(local("23:59:00"), madrid))
        assertTrue(NightMode.AUTO.active(local("03:00:00"), madrid))
        assertTrue(NightMode.AUTO.active(local("06:59:59"), madrid))
        assertFalse(NightMode.AUTO.active(local("07:00:00"), madrid))
        // The same instant is daytime in New York (15:00 there).
        assertFalse(NightMode.AUTO.active(local("21:00:00"), ZoneId.of("America/New_York")))
    }

    @Test
    fun `off and on ignore the time`() {
        assertFalse(NightMode.OFF.active(local("03:00:00"), madrid))
        assertTrue(NightMode.ON.active(local("12:00:00"), madrid))
    }

    @Test
    fun `the choices are stored and off by default`() =
        runBlocking {
            val dir: File = Files.createTempDirectory("display").toFile()
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                val store =
                    DisplaySettingsStore(
                        PreferenceDataStoreFactory.create(scope = scope) { File(dir, "d.preferences_pb") },
                    )
                assertEquals(NightMode.OFF, store.nightMode.first())
                store.setNightMode(NightMode.AUTO)
                assertEquals(NightMode.AUTO, store.nightMode.first())
                assertFalse(store.appLock.first())
                store.setAppLock(true)
                assertTrue(store.appLock.first())
            } finally {
                scope.cancel()
                dir.deleteRecursively()
            }
        }
}

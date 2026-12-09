package eu.elraro.babytracker.ui.lock

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class AppLockTest {
    private val t0 = Instant.parse("2026-10-08T22:00:00Z")

    @Test
    fun `locked when the process starts, until unlocked`() {
        val lock = AppLock()
        assertTrue(lock.locked.value)
        lock.foregrounded(t0)
        assertTrue(lock.locked.value)
        lock.unlock()
        assertFalse(lock.locked.value)
    }

    @Test
    fun `a short trip away keeps it open, a minute or more locks it again`() {
        val lock = AppLock().apply { unlock() }
        lock.backgrounded(t0)
        lock.foregrounded(t0.plusSeconds(59))
        assertFalse(lock.locked.value)

        lock.backgrounded(t0.plusSeconds(100))
        lock.foregrounded(t0.plusSeconds(160))
        assertTrue(lock.locked.value)
    }

    @Test
    fun `the system's PIN screen is not leaving the app`() {
        val lock = AppLock()
        lock.authenticating = true
        lock.backgrounded(t0)
        lock.authenticating = false
        lock.unlock()
        lock.foregrounded(t0.plusSeconds(300))
        assertFalse(lock.locked.value)
    }
}

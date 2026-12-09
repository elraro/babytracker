package eu.elraro.babytracker.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import eu.elraro.babytracker.FakeTime
import eu.elraro.babytracker.data.local.AppDatabase
import eu.elraro.babytracker.data.repository.BabyRepository
import eu.elraro.babytracker.selection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BabySelectionTest {
    private val db =
        Room
            .inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    private val babies = BabyRepository(db, FakeTime()) {}

    @After
    fun tearDown() = db.close()

    @Test
    fun `the oldest baby is shown until another is chosen, per phone`() =
        runTest {
            val phone = babies.selection()
            assertNull(phone.current())
            val younger = babies.create("Younger", LocalDate.of(2026, 9, 1))
            assertEquals(younger.id, phone.current()?.id)
            val older = babies.create("Older", LocalDate.of(2024, 5, 1))
            // Nothing chosen yet: the oldest.
            assertEquals(older.id, phone.current()?.id)
            assertEquals(listOf(older.id, younger.id), phone.all.first().map { it.id })

            phone.select(younger.id)
            assertEquals(younger.id, phone.baby.first()?.id)
            // The other parent's phone keeps its own choice.
            assertEquals(older.id, babies.selection().current()?.id)

            // A choice that no longer exists (removed on the other phone) falls back to the oldest.
            phone.select("gone")
            assertEquals(older.id, phone.current()?.id)
        }
}

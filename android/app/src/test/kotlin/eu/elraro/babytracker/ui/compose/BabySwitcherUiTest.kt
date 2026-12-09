package eu.elraro.babytracker.ui.compose

import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import eu.elraro.babytracker.domain.Baby
import eu.elraro.babytracker.ui.theme.BabyTrackerTheme
import eu.elraro.babytracker.ui.today.BabySwitcher
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BabySwitcherUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val ana = Baby("a", "Ana", LocalDate.of(2026, 7, 1))
    private val leo = Baby("l", "Leo", LocalDate.of(2026, 7, 1))

    @Test
    fun `one baby shows no switcher`() {
        compose.setContent { BabyTrackerTheme { BabySwitcher(listOf(ana), ana, onSelect = {}) } }
        compose.onNodeWithText("Ana").assertDoesNotExist()
    }

    @Test
    fun `with two babies the one shown is selected and the other can be chosen`() {
        val chosen = mutableListOf<String>()
        compose.setContent { BabyTrackerTheme { BabySwitcher(listOf(ana, leo), ana, onSelect = { chosen += it }) } }
        compose.onNodeWithText("Ana").assertIsSelected()
        compose.onNodeWithText("Leo").performClick()
        assertEquals(listOf("l"), chosen)
    }
}

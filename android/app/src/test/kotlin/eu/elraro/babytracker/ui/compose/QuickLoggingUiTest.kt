package eu.elraro.babytracker.ui.compose

import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.domain.DiaperKind
import eu.elraro.babytracker.ui.theme.BabyTrackerTheme
import eu.elraro.babytracker.ui.today.BottleSheet
import eu.elraro.babytracker.ui.today.DiaperSheet
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A bottle or a diaper takes one tap to open the sheet and one to log (AGENTS.md §8). */
@RunWith(RobolectricTestRunner::class)
class QuickLoggingUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `a bottle is logged with one tap on an amount, optionally a few minutes ago`() {
        val logged = mutableListOf<Pair<Int, Int>>()
        compose.setContent {
            BabyTrackerTheme {
                BottleSheet(onAmount = {
                    ml,
                    ago,
                    ->
                    logged += ml to ago
                }, onOtherAmount = {}, onDismiss = {})
            }
        }
        compose.onNodeWithText("90 ml").assertHeightIsAtLeast(56.dp).performClick()
        compose.onNodeWithText("10 min ago").performClick()
        compose.onNodeWithText("150 ml").performClick()
        assertEquals(listOf(90 to 0, 150 to 10), logged)
    }

    @Test
    fun `a diaper is logged with one tap on its kind`() {
        val logged = mutableListOf<Pair<DiaperKind, Int>>()
        compose.setContent {
            BabyTrackerTheme {
                DiaperSheet(onKind = {
                    kind,
                    ago,
                    ->
                    logged += kind to ago
                }, onDismiss = {})
            }
        }
        compose.onNodeWithText("Wet").assertHeightIsAtLeast(56.dp).performClick()
        assertEquals(listOf(DiaperKind.WET to 0), logged)
    }

    @Test
    @Config(qualifiers = "es")
    fun `the sheets speak Spanish`() {
        val logged = mutableListOf<Int>()
        compose.setContent {
            BabyTrackerTheme { BottleSheet(onAmount = { _, ago -> logged += ago }, onOtherAmount = {}, onDismiss = {}) }
        }
        compose.onNodeWithText("Ahora").assertExists()
        compose.onNodeWithText("hace 5 min", substring = true, ignoreCase = true).performClick()
        compose.onNodeWithText("120 ml").performClick()
        assertEquals(listOf(5), logged)
    }
}

package eu.elraro.babytracker.ui.compose

import androidx.compose.foundation.layout.Column
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import eu.elraro.babytracker.data.update.UpdateState
import eu.elraro.babytracker.ui.settings.ImportSection
import eu.elraro.babytracker.ui.settings.ImportUiState
import eu.elraro.babytracker.ui.settings.UpdatesSection
import eu.elraro.babytracker.ui.theme.BabyTrackerTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class SettingsSectionsUiTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun `the update check is off by default and the whole row turns it on`() {
        val changes = mutableListOf<Boolean>()
        compose.setContent {
            BabyTrackerTheme { UpdatesSection(UpdateState(), onEnabled = { changes += it }, onCheckNow = {}) }
        }
        compose.onNode(isToggleable()).assertIsOff()
        // No "Check now" until the user opts in: nothing is sent to GitHub before that.
        compose.onNodeWithText("Check now").assertDoesNotExist()
        compose.onNodeWithText("Tell me about new versions").performClick()
        assertEquals(listOf(true), changes)
    }

    @Test
    fun `when on, the check can be run by hand`() {
        var checks = 0
        compose.setContent {
            BabyTrackerTheme { UpdatesSection(UpdateState(enabled = true), onEnabled = {}, onCheckNow = { checks++ }) }
        }
        compose.onNode(isToggleable()).assertIsOn()
        compose.onNodeWithText("Check now").performClick()
        assertEquals(1, checks)
    }

    @Test
    fun `an import reports what it added, skipped and could not use`() {
        compose.setContent {
            BabyTrackerTheme {
                Column { ImportSection(ImportUiState.Done(added = 12, duplicates = 3, unusable = 1), {}, {}, {}) }
            }
        }
        compose.onNodeWithText("12 records added.").assertExists()
        compose.onNodeWithText("3 were already here.").assertExists()
        compose.onNodeWithText("1 could not be added", substring = true).assertExists()
    }

    @Test
    @Config(qualifiers = "es")
    fun `an import with nothing new says so in Spanish`() {
        compose.setContent {
            BabyTrackerTheme {
                Column {
                    ImportSection(
                        ImportUiState.Done(added = 0, duplicates = 5, unusable = 0),
                        {},
                        {},
                        {},
                    )
                }
            }
        }
        compose.onNodeWithText("Se han añadido 0 registros.").assertExists()
        compose.onNodeWithText("5 ya estaban.").assertExists()
        compose.onNodeWithText("no se ha", substring = true).assertDoesNotExist()
    }
}

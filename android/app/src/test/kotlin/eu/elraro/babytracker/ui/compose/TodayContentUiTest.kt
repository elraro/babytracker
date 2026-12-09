package eu.elraro.babytracker.ui.compose

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHeightIsAtLeast
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.domain.Baby
import eu.elraro.babytracker.domain.EventType
import eu.elraro.babytracker.domain.Feeding
import eu.elraro.babytracker.ui.theme.BabyTrackerTheme
import eu.elraro.babytracker.ui.today.BreastfeedActions
import eu.elraro.babytracker.ui.today.OtherRecordsSheet
import eu.elraro.babytracker.ui.today.TodayActions
import eu.elraro.babytracker.ui.today.TodayContent
import eu.elraro.babytracker.ui.today.TodayUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class TodayContentUiTest {
    @get:Rule
    val compose = createComposeRule()

    private val taps = mutableListOf<String>()
    private val actions =
        TodayActions(
            onPreviousDay = { taps += "previous" },
            onNextDay = { taps += "next" },
            onAddBottle = { taps += "bottle" },
            onAddDiaper = { taps += "diaper" },
            onSleep = { taps += "sleep" },
            onWake = { taps += "wake" },
            onAddPastSleep = {},
            onAdd = {},
            onMore = { taps += "more" },
            breastfeed = BreastfeedActions(onStart = {}, onEnd = {}, onAddPast = {}),
            onFilter = {},
            onEdit = {},
        )
    private val state =
        TodayUiState(
            loading = false,
            baby = Baby("b", "Ana", LocalDate.of(2026, 7, 1)),
            day = LocalDate.of(2026, 10, 8),
        )

    @Test
    fun `the main actions are large and open with one tap`() {
        compose.setContent { BabyTrackerTheme { TodayContent(state, actions) } }
        listOf("Bottle" to "bottle", "Diaper" to "diaper", "Sleep" to "sleep").forEach { (label, tap) ->
            // A filter chip and a card title say "Sleep" too: the action is the button. The list
            // composes only what is on screen, so scroll to it first.
            val button = hasText(label) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button)
            compose.onNode(hasScrollAction()).performScrollToNode(button)
            compose.onNode(button).assertHeightIsAtLeast(56.dp).performClick()
            assertEquals(tap, taps.last())
        }
    }

    @Test
    fun `a formula-fed baby's main screen offers no breastfeeding, a breastfed one no bottle`() {
        var feeding by mutableStateOf(Feeding.FORMULA)
        compose.setContent {
            BabyTrackerTheme { TodayContent(state.copy(baby = state.baby!!.copy(feeding = feeding)), actions) }
        }
        compose.onAllNodes(hasText("Breast", substring = true)).assertCountEquals(0)
        compose
            .onNode(
                hasText("Bottle") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button),
            ).assertExists()

        feeding = Feeding.BREAST
        compose.onAllNodes(hasText("Bottle", substring = true)).assertCountEquals(0)
        compose
            .onAllNodes(hasText("Breast", substring = true))
            .fetchSemanticsNodes()
            .isNotEmpty()
            .let(::assertTrue)

        // Not given: everything, as before.
        feeding = Feeding.MIXED
        compose
            .onAllNodes(hasText("Bottle", substring = true))
            .fetchSemanticsNodes()
            .isNotEmpty()
            .let(::assertTrue)
        compose
            .onAllNodes(hasText("Breast", substring = true))
            .fetchSemanticsNodes()
            .isNotEmpty()
            .let(::assertTrue)
    }

    @Test
    fun `what the main screen leaves out is first under More`() {
        val opened = mutableListOf<EventType>()
        compose.setContent {
            BabyTrackerTheme {
                OtherRecordsSheet(
                    onType = { opened += it },
                    onDismiss = {},
                    hiddenFeeding = listOf(EventType.BREASTFEED),
                )
            }
        }
        compose.onNodeWithText("Breastfeeding").performClick()
        assertEquals(listOf(EventType.BREASTFEED), opened)
    }

    @Test
    fun `everything that can be tapped says what it is`() {
        compose.setContent { BabyTrackerTheme { TodayContent(state, actions) } }
        val unlabelled =
            compose
                .onAllNodes(hasClickAction() and hasNoLabel)
                .fetchSemanticsNodes()
        assertTrue("unlabelled: ${unlabelled.map { it.config }}", unlabelled.isEmpty())
        // Sanity: the query does find the buttons.
        assertTrue(compose.onAllNodes(hasClickAction()).fetchSemanticsNodes().size >= 3)
    }

    private val hasNoLabel =
        SemanticsMatcher("has neither text nor a content description") { node ->
            val text =
                node.config
                    .getOrNull(SemanticsProperties.Text)
                    .orEmpty()
                    .joinToString { it.text }
            val description =
                node.config
                    .getOrNull(SemanticsProperties.ContentDescription)
                    .orEmpty()
                    .joinToString()
            val children =
                node.children.any { child ->
                    child.config.getOrNull(SemanticsProperties.Text)?.isNotEmpty() == true ||
                        child.config.getOrNull(SemanticsProperties.ContentDescription)?.isNotEmpty() == true
                }
            text.isBlank() &&
                description.isBlank() &&
                !children &&
                node.config.getOrNull(SemanticsActions.OnClick) != null
        }
}

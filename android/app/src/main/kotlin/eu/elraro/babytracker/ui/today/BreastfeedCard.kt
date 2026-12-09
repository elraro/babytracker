package eu.elraro.babytracker.ui.today

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.BreastSide
import eu.elraro.babytracker.domain.Event
import eu.elraro.babytracker.ui.common.Formatters
import eu.elraro.babytracker.ui.common.durationText
import java.time.Duration
import java.time.LocalDate

/**
 * The feed going on, or the last one, and one tap to start, switch side or finish. The
 * side opposite to the last one is the filled button: that is where the next feed usually
 * starts.
 */
@Composable
internal fun BreastfeedCard(
    open: Event?,
    last: Event?,
    formatters: Formatters,
    today: LocalDate,
    actions: BreastfeedActions,
) {
    ElevatedCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = stringResource(R.string.card_breastfeed),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(breastfeedValue(open, last, formatters, today), style = MaterialTheme.typography.titleLarge)
            val openSide = open?.breastSide
            if (open != null && openSide != null) {
                Text(
                    text = stringResource(R.string.breastfeed_since, formatters.timeOn(open.startedAt, today)),
                    style = MaterialTheme.typography.bodyLarge,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = { actions.onStart(openSide.opposite) },
                        modifier = Modifier.weight(1f).heightIn(min = ButtonHeight),
                    ) {
                        Text(stringResource(R.string.action_switch_breast), textAlign = TextAlign.Center)
                    }
                    Button(onClick = actions.onEnd, modifier = Modifier.weight(1f).heightIn(min = ButtonHeight)) {
                        Text(stringResource(R.string.action_end_breastfeed), textAlign = TextAlign.Center)
                    }
                }
            } else {
                val next = last?.breastSide?.opposite ?: BreastSide.LEFT
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        BreastSide.LEFT to R.string.action_start_left,
                        BreastSide.RIGHT to R.string.action_start_right,
                    ).forEach { (side, description) ->
                        val modifier = Modifier.weight(1f).heightIn(min = ButtonHeight)
                        SideButton(side, filled = side == next, description = description, modifier = modifier) {
                            actions.onStart(side)
                        }
                    }
                }
                TextButton(
                    onClick = actions.onAddPast,
                    modifier = Modifier.heightIn(min = 48.dp),
                    contentPadding = PaddingValues(horizontal = 0.dp),
                ) {
                    Text(stringResource(R.string.action_add_past_breastfeed))
                }
            }
        }
    }
}

@Composable
private fun SideButton(
    side: BreastSide,
    filled: Boolean,
    @StringRes description: Int,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val spoken = stringResource(description)
    val labelled = modifier.semantics { contentDescription = spoken }
    val label: @Composable () -> Unit = {
        Text(
            stringResource(side.label),
            style = MaterialTheme.typography.titleMedium,
        )
    }
    if (filled) {
        Button(onClick = onClick, modifier = labelled) { label() }
    } else {
        FilledTonalButton(onClick = onClick, modifier = labelled) { label() }
    }
}

@Composable
private fun breastfeedValue(
    open: Event?,
    last: Event?,
    formatters: Formatters,
    today: LocalDate,
): String {
    val shown = open ?: last ?: return stringResource(R.string.card_no_breastfeed)
    val side = stringResource((shown.breastSide ?: BreastSide.BOTH).rowLabel)
    if (shown === open) return side
    val ended = shown.endedAt
    val detail =
        if (ended ==
            null
        ) {
            side
        } else {
            stringResource(R.string.value_two_parts, side, durationText(Duration.between(shown.startedAt, ended)))
        }
    return stringResource(R.string.value_time_and_detail, formatters.timeOn(shown.startedAt, today), detail)
}

private val ButtonHeight = 64.dp

package eu.elraro.babytracker.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R

/** Minutes before now offered by the quick sheets; 0 is "now", the default. */
val QuickMinutesAgo = listOf(0, 5, 10, 15)

/**
 * "Now · 5 min ago · 10 min ago · 15 min ago": logging a moment ago stays two taps away
 * (the choice, then the amount or kind), and "now" needs no extra tap.
 */
@Composable
fun WhenChips(
    minutesAgo: Int,
    onSelect: (Int) -> Unit,
) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        QuickMinutesAgo.forEach { minutes ->
            FilterChip(
                selected = minutesAgo == minutes,
                onClick = { onSelect(minutes) },
                label = {
                    Text(
                        if (minutes == 0) {
                            stringResource(R.string.when_now)
                        } else {
                            stringResource(R.string.when_minutes_ago, minutes)
                        },
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

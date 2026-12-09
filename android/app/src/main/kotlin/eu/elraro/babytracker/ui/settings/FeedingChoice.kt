package eu.elraro.babytracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.Feeding

/** Breast milk, mixed or formula: which feeding actions the main screen offers. Not given reads as mixed. */
@Composable
internal fun FeedingChoice(
    selected: Feeding?,
    onSelect: (Feeding) -> Unit,
) {
    val shown = selected ?: Feeding.MIXED
    Text(stringResource(R.string.field_feeding), style = MaterialTheme.typography.labelLarge)
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(
            Feeding.BREAST to R.string.feeding_breast,
            Feeding.MIXED to R.string.feeding_mixed,
            Feeding.FORMULA to R.string.feeding_formula,
        ).forEach { (value, label) ->
            FilterChip(
                selected = shown == value,
                onClick = { onSelect(value) },
                label = { Text(stringResource(label)) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
    Text(
        stringResource(R.string.field_feeding_note),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

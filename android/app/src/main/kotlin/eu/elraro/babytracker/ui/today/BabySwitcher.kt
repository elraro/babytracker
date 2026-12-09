package eu.elraro.babytracker.ui.today

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.Baby

/**
 * Which baby this phone shows and records for, as one chip per baby. Shown only when the
 * family has more than one (docs/ARCHITECTURE.md §10, D8).
 */
@Composable
fun BabySwitcher(
    babies: List<Baby>,
    selected: Baby?,
    onSelect: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (babies.size < 2) return
    val description = stringResource(R.string.baby_switcher_description)
    Row(
        modifier =
            modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .selectableGroup()
                .semantics { contentDescription = description },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        babies.forEach { baby ->
            FilterChip(
                selected = baby.id == selected?.id,
                onClick = { onSelect(baby.id) },
                label = { Text(baby.name) },
                modifier = Modifier.heightIn(min = 48.dp),
            )
        }
    }
}

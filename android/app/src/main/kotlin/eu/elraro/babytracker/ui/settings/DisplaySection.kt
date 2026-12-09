package eu.elraro.babytracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.ui.common.PrimaryActionHeight
import eu.elraro.babytracker.ui.common.rememberFormatters
import eu.elraro.babytracker.ui.theme.NightMode

/** Night colours: off, automatic at night, or always. */
@Composable
fun DisplaySection(
    nightMode: NightMode,
    onNightMode: (NightMode) -> Unit,
) {
    val formatters = rememberFormatters()
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.settings_night_mode), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.settings_night_mode_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    Column(Modifier.selectableGroup()) {
        NightMode.entries.forEach { mode ->
            val label =
                when (mode) {
                    NightMode.OFF -> stringResource(R.string.night_off)
                    NightMode.AUTO ->
                        stringResource(
                            R.string.night_auto,
                            formatters.timeOfDay(NightMode.NIGHT_FROM.toSecondOfDay() / SECONDS_PER_MINUTE),
                            formatters.timeOfDay(NightMode.NIGHT_UNTIL.toSecondOfDay() / SECONDS_PER_MINUTE),
                        )
                    NightMode.ON -> stringResource(R.string.night_on)
                }
            Row(
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .heightIn(min = PrimaryActionHeight)
                        .selectable(
                            selected = mode == nightMode,
                            role = Role.RadioButton,
                            onClick = { onNightMode(mode) },
                        ).padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RadioButton(selected = mode == nightMode, onClick = null)
                Text(label, modifier = Modifier.padding(start = 16.dp), style = MaterialTheme.typography.bodyLarge)
            }
        }
    }
}

private const val SECONDS_PER_MINUTE = 60

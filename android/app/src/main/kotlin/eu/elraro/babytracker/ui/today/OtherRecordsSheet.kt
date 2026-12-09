package eu.elraro.babytracker.ui.today

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Notes
import androidx.compose.material.icons.outlined.ChildCare
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.LocalDrink
import androidx.compose.material.icons.outlined.Medication
import androidx.compose.material.icons.outlined.Restaurant
import androidx.compose.material.icons.outlined.Straighten
import androidx.compose.material.icons.outlined.Thermostat
import androidx.compose.material.icons.outlined.Vaccines
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.EventType

/** The records that are not made every day, one tap each. */
val OtherRecordTypes =
    listOf(
        EventType.MEASUREMENT,
        EventType.MEDICATION,
        EventType.TEMPERATURE,
        EventType.FOOD,
        EventType.MILESTONE,
        EventType.VACCINE,
        EventType.NOTE,
    )

val EventType.icon: ImageVector
    get() =
        when (this) {
            EventType.MEDICATION -> Icons.Outlined.Medication
            EventType.TEMPERATURE -> Icons.Outlined.Thermostat
            EventType.FOOD -> Icons.Outlined.Restaurant
            EventType.MILESTONE -> Icons.Outlined.EmojiEvents
            EventType.VACCINE -> Icons.Outlined.Vaccines
            EventType.MEASUREMENT -> Icons.Outlined.Straighten
            EventType.BREASTFEED -> Icons.Outlined.ChildCare
            EventType.BOTTLE -> Icons.Outlined.LocalDrink
            else -> Icons.AutoMirrored.Outlined.Notes
        }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OtherRecordsSheet(
    onType: (EventType) -> Unit,
    onDismiss: () -> Unit,
    /** Feeding records the main screen leaves out for this baby, listed first. */
    hiddenFeeding: List<EventType> = emptyList(),
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier =
                Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(stringResource(R.string.other_records_title), style = MaterialTheme.typography.headlineSmall)
            (hiddenFeeding + OtherRecordTypes).forEach { type ->
                FilledTonalButton(
                    onClick = { onType(type) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp),
                ) {
                    // Decorative: the label names the record.
                    Icon(type.icon, contentDescription = null, modifier = Modifier.size(20.dp))
                    Text(
                        text = stringResource(type.title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(start = 12.dp).weight(1f),
                    )
                }
            }
        }
    }
}

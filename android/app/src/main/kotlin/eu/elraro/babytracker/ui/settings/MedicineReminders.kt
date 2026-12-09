package eu.elraro.babytracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.MAX_NAME_LENGTH
import eu.elraro.babytracker.surfaces.MedicineReminder
import eu.elraro.babytracker.surfaces.SurfaceSettings
import eu.elraro.babytracker.ui.common.TimePickerDialog
import eu.elraro.babytracker.ui.common.rememberFormatters
import java.time.LocalTime

/** The daily medicine reminders of this phone: one row each, and a button to add one. */
@Composable
internal fun MedicineReminders(
    reminders: List<MedicineReminder>,
    names: List<String>,
    babyNames: Map<String, String>,
    onAdd: (name: String, minuteOfDay: Int) -> Unit,
    onRemove: (index: Int) -> Unit,
) {
    val formatters = rememberFormatters()
    var adding by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.settings_medicine_reminders), style = MaterialTheme.typography.bodyLarge)
        Text(
            stringResource(R.string.settings_medicine_reminders_detail),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    reminders.forEachIndexed { index, reminder ->
        val time = formatters.timeOfDay(reminder.minuteOfDay)
        ListItem(
            headlineContent = { Text(stringResource(R.string.settings_medicine_reminder_row, reminder.name, time)) },
            supportingContent =
                babyNames[reminder.babyId]?.let { baby ->
                    { Text(stringResource(R.string.settings_medicine_reminder_for, baby)) }
                },
            trailingContent = {
                IconButton(onClick = { onRemove(index) }) {
                    Icon(
                        Icons.Outlined.Delete,
                        contentDescription = stringResource(R.string.action_remove_medicine_reminder, reminder.name),
                    )
                }
            },
        )
    }
    if (reminders.size < SurfaceSettings.MAX_MEDICINE_REMINDERS) {
        TextButton(
            onClick = { adding = true },
            modifier = Modifier.padding(horizontal = 8.dp).heightIn(min = 48.dp),
        ) { Text(stringResource(R.string.action_add_medicine_reminder)) }
    }
    if (adding) {
        AddMedicineReminderDialog(
            names = names,
            onDismiss = { adding = false },
            onConfirm = { name, minute ->
                adding = false
                onAdd(name, minute)
            },
        )
    }
}

@Composable
private fun AddMedicineReminderDialog(
    names: List<String>,
    onDismiss: () -> Unit,
    onConfirm: (String, Int) -> Unit,
) {
    val formatters = rememberFormatters()
    var name by rememberSaveable { mutableStateOf(names.firstOrNull().orEmpty()) }
    var minute by rememberSaveable { mutableStateOf(DEFAULT_MINUTE) }
    var picking by rememberSaveable { mutableStateOf(false) }
    val time = LocalTime.of(minute / MINUTES_PER_HOUR, minute % MINUTES_PER_HOUR)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.medicine_reminder_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(MAX_NAME_LENGTH) },
                    label = { Text(stringResource(R.string.field_medicine)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (names.isNotEmpty()) {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        names.forEach { used ->
                            FilterChip(
                                selected = name.trim().equals(used.trim(), ignoreCase = true),
                                onClick = { name = used },
                                label = { Text(used) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            )
                        }
                    }
                }
                Text(stringResource(R.string.field_reminder_time), style = MaterialTheme.typography.labelLarge)
                OutlinedButton(onClick = { picking = true }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(formatters.timeOfDay(minute))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(name, minute) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.action_ok))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
    if (picking) {
        TimePickerDialog(
            initial = time,
            is24Hour = formatters.is24Hour,
            onDismiss = { picking = false },
            onConfirm = {
                picking = false
                minute = it.hour * MINUTES_PER_HOUR + it.minute
            },
        )
    }
}

private const val MINUTES_PER_HOUR = 60

/** 09:00, a usual time for a morning vitamin. */
private const val DEFAULT_MINUTE = 9 * MINUTES_PER_HOUR

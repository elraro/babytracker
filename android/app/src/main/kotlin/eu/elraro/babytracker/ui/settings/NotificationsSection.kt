package eu.elraro.babytracker.ui.settings

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.elraro.babytracker.R
import eu.elraro.babytracker.surfaces.Notifications
import eu.elraro.babytracker.surfaces.SurfaceSettings
import eu.elraro.babytracker.ui.common.rememberFormatters

/**
 * The sleep notification and the two reminders. Turning one on asks for the notification
 * permission (Android 13+) when it is missing.
 */
@Composable
fun NotificationsSection(
    settings: SurfaceSettings,
    actions: NotificationActions,
    medicines: MedicineChoices = MedicineChoices(),
) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(Notifications.allowed(context)) }
    // Back from Android settings or the permission dialog: read again.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { allowed = Notifications.allowed(context) }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            allowed = Notifications.allowed(context)
        }
    val ensurePermission = {
        if (!allowed && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    SwitchRow(
        title = R.string.settings_sleep_notification,
        detail = R.string.settings_sleep_notification_detail,
        checked = settings.sleepNotification,
    ) {
        if (it) ensurePermission()
        actions.onSleepNotification(it)
    }
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(stringResource(R.string.settings_bottle_reminder), style = MaterialTheme.typography.bodyLarge)
        val formatters = rememberFormatters()
        FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            (listOf(0) + SurfaceSettings.BOTTLE_INTERVALS).forEach { minutes ->
                FilterChip(
                    selected = settings.bottleReminderMinutes == minutes,
                    onClick = {
                        if (minutes > 0) ensurePermission()
                        actions.onBottleReminder(minutes)
                    },
                    label = {
                        Text(
                            if (minutes == 0) {
                                stringResource(R.string.settings_reminder_off)
                            } else {
                                stringResource(
                                    R.string.settings_reminder_hours,
                                    formatters.tenths(
                                        minutes * TENTHS / MINUTES_PER_HOUR,
                                    ),
                                )
                            },
                        )
                    },
                    modifier = Modifier.heightIn(min = 48.dp),
                )
            }
        }
    }
    SwitchRow(
        title = R.string.settings_sleep_reminder,
        detail = R.string.settings_sleep_reminder_detail,
        checked = settings.sleepReminder,
    ) {
        if (it) ensurePermission()
        actions.onSleepReminder(it)
    }
    if (medicines.babyId != null) {
        MedicineReminders(
            reminders = settings.medicineReminders,
            names = medicines.names,
            babyNames = medicines.babyNames,
            onAdd = { name, minute ->
                ensurePermission()
                actions.onAddMedicine(name, minute)
            },
            onRemove = actions.onRemoveMedicine,
        )
    }
    Text(
        text = stringResource(R.string.settings_notifications_note),
        modifier = Modifier.padding(horizontal = 16.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    if (settings.anyNotification && !allowed) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(stringResource(R.string.settings_notifications_blocked), color = MaterialTheme.colorScheme.error)
            TextButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
                    )
                },
                modifier = Modifier.heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.action_open_android_settings)) }
        }
    }
}

@Composable
private fun SwitchRow(
    title: Int,
    detail: Int,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(detail)) },
        // The switch is part of the row's toggle; it adds no separate action.
        trailingContent = { Switch(checked = checked, onCheckedChange = null) },
        modifier = Modifier.fillMaxWidth().toggleable(value = checked, role = Role.Switch, onValueChange = onChange),
    )
}

private const val TENTHS = 10
private const val MINUTES_PER_HOUR = 60

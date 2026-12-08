package eu.elraro.babytracker.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.ui.common.PasswordField
import eu.elraro.babytracker.ui.common.rememberFormatters

/** The family's signed-in devices, each of which can be signed out. */
@Composable
fun DevicesDialog(
    state: DevicesUiState,
    onRevoke: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val formatters = rememberFormatters()
    var confirming by rememberSaveable { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.devices_title)) },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(stringResource(R.string.devices_intro), style = MaterialTheme.typography.bodyMedium)
                if (state.loading) CircularProgressIndicator()
                state.devices.forEach { device ->
                    ListItem(
                        headlineContent = { Text(device.name) },
                        supportingContent = {
                            Text(
                                if (device.isThisPhone) {
                                    stringResource(R.string.devices_this_phone)
                                } else {
                                    stringResource(R.string.devices_last_seen, formatters.dateTime(device.lastSeen))
                                },
                            )
                        },
                        trailingContent = {
                            TextButton(
                                onClick = { confirming = device.id },
                                enabled = !state.working,
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(stringResource(R.string.action_sign_out_device))
                            }
                        },
                    )
                }
                state.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) } },
    )
    val target = state.devices.firstOrNull { it.id == confirming }
    if (target != null) {
        AlertDialog(
            onDismissRequest = { confirming = null },
            title = { Text(stringResource(R.string.devices_confirm_title, target.name)) },
            text = {
                Text(
                    stringResource(
                        if (target.isThisPhone) R.string.devices_confirm_this_phone else R.string.devices_confirm_other,
                    ),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirming = null
                        onRevoke(target.id)
                    },
                ) { Text(stringResource(R.string.action_sign_out_device)) }
            },
            dismissButton = {
                TextButton(onClick = { confirming = null }) { Text(stringResource(R.string.action_cancel)) }
            },
        )
    }
}

/** Current password, new password twice. The server signs the user's other devices out. */
@Composable
fun PasswordDialog(
    state: PasswordUiState,
    onSave: (current: String, new: String) -> Unit,
    onDismiss: () -> Unit,
) {
    var current by rememberSaveable { mutableStateOf("") }
    var new by rememberSaveable { mutableStateOf("") }
    var repeat by rememberSaveable { mutableStateOf("") }
    if (state.done) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.password_changed_title)) },
            text = { Text(stringResource(R.string.password_changed_body)) },
            confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_ok)) } },
        )
        return
    }
    val tooShort = new.isNotEmpty() && new.length < AccountViewModel.MIN_PASSWORD
    val mismatch = repeat.isNotEmpty() && repeat != new
    val valid =
        current.isNotEmpty() &&
            new.length in AccountViewModel.MIN_PASSWORD..AccountViewModel.MAX_PASSWORD &&
            repeat == new
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.password_change_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.password_change_intro), style = MaterialTheme.typography.bodyMedium)
                PasswordField(
                    value = current,
                    onValueChange = { current = it },
                    label = R.string.field_current_password,
                    imeAction = ImeAction.Next,
                    enabled = !state.saving,
                )
                PasswordField(
                    value = new,
                    onValueChange = { new = it.take(AccountViewModel.MAX_PASSWORD) },
                    label = R.string.field_new_password,
                    error = if (tooShort) R.string.error_password_length else null,
                    imeAction = ImeAction.Next,
                    enabled = !state.saving,
                )
                PasswordField(
                    value = repeat,
                    onValueChange = { repeat = it.take(AccountViewModel.MAX_PASSWORD) },
                    label = R.string.field_repeat_password,
                    error = if (mismatch) R.string.error_password_mismatch else null,
                    enabled = !state.saving,
                )
                state.error?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(onClick = { onSave(current, new) }, enabled = valid && !state.saving) {
                Text(stringResource(R.string.action_save))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

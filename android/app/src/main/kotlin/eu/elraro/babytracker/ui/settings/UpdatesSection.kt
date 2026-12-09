package eu.elraro.babytracker.ui.settings

import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import eu.elraro.babytracker.BuildConfig
import eu.elraro.babytracker.R
import eu.elraro.babytracker.data.update.UpdateChecker
import eu.elraro.babytracker.data.update.UpdateState
import eu.elraro.babytracker.data.update.Versions

@Composable
fun UpdatesSection(
    state: UpdateState,
    onEnabled: (Boolean) -> Unit,
    onCheckNow: () -> Unit,
) {
    val context = LocalContext.current
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_update_check)) },
        supportingContent = { Text(stringResource(R.string.settings_update_check_detail)) },
        // The switch is part of the row's toggle; it adds no separate action.
        trailingContent = { Switch(checked = state.enabled, onCheckedChange = null) },
        modifier =
            Modifier.fillMaxWidth().toggleable(
                value = state.enabled,
                role = Role.Switch,
                onValueChange = onEnabled,
            ),
    )
    Column(Modifier.padding(horizontal = 16.dp)) {
        Text(
            stringResource(R.string.settings_version_installed, BuildConfig.VERSION_NAME),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val latest = state.latest
        if (state.enabled && latest != null && Versions.newer(latest, BuildConfig.VERSION_NAME)) {
            Text(
                stringResource(R.string.update_available_title, latest.removePrefix("v")),
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        if (state.enabled) {
            Row {
                if (latest != null && Versions.newer(latest, BuildConfig.VERSION_NAME)) {
                    TextButton(
                        onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, UpdateChecker.releasePage(latest).toUri()))
                        },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) { Text(stringResource(R.string.action_open_release)) }
                }
                TextButton(onClick = onCheckNow, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.action_check_now))
                }
            }
        }
    }
}

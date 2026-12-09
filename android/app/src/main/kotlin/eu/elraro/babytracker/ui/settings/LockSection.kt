package eu.elraro.babytracker.ui.settings

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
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
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import eu.elraro.babytracker.R
import eu.elraro.babytracker.ui.lock.DeviceAuth

/**
 * Ask for the fingerprint or the phone's screen lock when opening the app. Turning it on
 * asks once, so that nobody can lock the owner out; without a screen lock it is unavailable.
 */
@Composable
fun LockSection(
    on: Boolean,
    onChange: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    var available by remember { mutableStateOf(DeviceAuth.available(context)) }
    // Back from Android's security settings: read again.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { available = DeviceAuth.available(context) }
    }
    val title = stringResource(R.string.lock_prompt_title)
    ListItem(
        headlineContent = { Text(stringResource(R.string.settings_app_lock)) },
        supportingContent = {
            Text(
                stringResource(
                    if (available) R.string.settings_app_lock_detail else R.string.settings_app_lock_unavailable,
                ),
            )
        },
        // The switch is part of the row's toggle; it adds no separate action.
        trailingContent = { Switch(checked = on, onCheckedChange = null, enabled = available || on) },
        modifier =
            Modifier.fillMaxWidth().toggleable(value = on, enabled = available || on, role = Role.Switch) { wanted ->
                val activity = context as? FragmentActivity
                if (!wanted) {
                    onChange(false)
                } else if (activity != null) {
                    DeviceAuth.prompt(activity, title, onSuccess = { onChange(true) }, onFailure = {})
                }
            },
    )
}

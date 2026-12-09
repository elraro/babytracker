package eu.elraro.babytracker.ui.settings

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import eu.elraro.babytracker.R
import eu.elraro.babytracker.ui.common.PrimaryActionHeight
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException

/** Import of a file made with "Export all records", and what it did. */
@Composable
fun ImportSection(
    state: ImportUiState,
    onStart: () -> Unit,
    onText: (String?) -> Unit,
    onFailed: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pick =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            onStart()
            scope.launch {
                val text = withContext(Dispatchers.IO) { readLimited(context, uri) }
                if (text == null) onFailed() else onText(text.getOrNull())
            }
        }
    Column(
        modifier = Modifier.padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(
            stringResource(R.string.import_csv_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = { pick.launch(MIME_TYPES) },
            enabled = state != ImportUiState.Working,
            modifier = Modifier.fillMaxWidth().heightIn(min = PrimaryActionHeight),
        ) {
            Text(stringResource(R.string.action_import_csv))
        }
        ImportOutcome(state)
    }
}

@Composable
private fun ImportOutcome(state: ImportUiState) {
    val style = MaterialTheme.typography.bodyMedium
    when (state) {
        ImportUiState.Idle, ImportUiState.Working -> Unit
        ImportUiState.Failed ->
            Text(
                stringResource(R.string.import_error),
                color = MaterialTheme.colorScheme.error,
                style = style,
            )
        ImportUiState.NotAnExport ->
            Text(stringResource(R.string.import_not_an_export), color = MaterialTheme.colorScheme.error, style = style)
        is ImportUiState.Done ->
            Column {
                Text(pluralStringResource(R.plurals.import_added, state.added, state.added), style = style)
                if (state.duplicates > 0) {
                    Text(
                        pluralStringResource(R.plurals.import_duplicates, state.duplicates, state.duplicates),
                        style = style,
                    )
                }
                if (state.unusable > 0) {
                    Text(
                        pluralStringResource(R.plurals.import_unusable, state.unusable, state.unusable),
                        color = MaterialTheme.colorScheme.error,
                        style = style,
                    )
                }
            }
    }
}

/**
 * The document as UTF-8 text; a failed result when it is larger than an export can
 * reasonably be, null when it cannot be read at all.
 */
private fun readLimited(
    context: Context,
    uri: Uri,
): Result<String>? =
    try {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val bytes = input.readNBytesCompat(MAX_BYTES + 1)
            if (bytes.size >
                MAX_BYTES
            ) {
                Result.failure(IOException("too large"))
            } else {
                Result.success(bytes.toString(Charsets.UTF_8))
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: SecurityException) {
        null
    }

/** InputStream.readNBytes needs API 33. */
private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
    val out = java.io.ByteArrayOutputStream()
    val buffer = ByteArray(BUFFER)
    while (out.size() < limit) {
        val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
        if (n < 0) break
        out.write(buffer, 0, n)
    }
    return out.toByteArray()
}

// Some file managers label CSV as plain text or as a spreadsheet.
private val MIME_TYPES = arrayOf("text/*", "application/csv", "application/vnd.ms-excel")

// Years of records are a few megabytes; anything far bigger is not an export.
private const val MAX_BYTES = 20 * 1024 * 1024
private const val BUFFER = 64 * 1024

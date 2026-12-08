package eu.elraro.babytracker.ui.stats

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import eu.elraro.babytracker.R
import eu.elraro.babytracker.ui.common.PrimaryActionHeight
import eu.elraro.babytracker.ui.common.SharedFiles
import eu.elraro.babytracker.ui.common.rememberFormatters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant

/** Makes the paediatrician report for what the screen shows and opens the share sheet. */
@Composable
internal fun ReportButton(state: StatsUiState) {
    val baby = state.baby ?: return
    if (state.stats == null && state.growth.isEmpty()) return
    val context = LocalContext.current
    val formatters = rememberFormatters()
    val scope = rememberCoroutineScope()
    var working by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val title = stringResource(R.string.report_share_title)
    Column {
        OutlinedButton(
            onClick = {
                working = true
                failed = false
                scope.launch {
                    try {
                        // Built in the activity's context, so in the language on screen.
                        val lines =
                            withContext(Dispatchers.Default) {
                                PediatricianReport.content(context, baby, state, formatters, Instant.now())
                            }
                        val uri = SharedFiles.write(context, FILE) { out -> ReportPdf.write(context, lines, out) }
                        failed = uri == null || !SharedFiles.share(context, uri, MIME_TYPE, title)
                    } finally {
                        // The button is never left disabled, whatever happened above.
                        working = false
                    }
                }
            },
            enabled = !working,
            modifier = Modifier.fillMaxWidth().heightIn(min = PrimaryActionHeight),
        ) {
            Text(stringResource(R.string.action_report))
        }
        Text(
            text = stringResource(if (failed) R.string.report_error else R.string.report_note),
            style = MaterialTheme.typography.bodySmall,
            color = if (failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val FILE = "babytracker-report.pdf"
private const val MIME_TYPE = "application/pdf"

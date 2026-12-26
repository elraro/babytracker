package eu.elraro.babytracker.ui.common

import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Hands a file the app made (a chart image, an export, a report) to another app chosen by
 * the user. Files are written to the app's cache (never backed up, cleared by the system)
 * and replaced by the next one of the same name, so no copies pile up; other apps get read
 * access to that one file only, through the FileProvider declared in the manifest.
 */
object SharedFiles {
    private const val DIRECTORY = "shared"

    /** Writes [name] with [write] (false = failed) and returns its shareable URI, or null. */
    suspend fun write(
        context: Context,
        name: String,
        write: (OutputStream) -> Boolean,
    ): Uri? =
        withContext(Dispatchers.IO) {
            try {
                val directory = File(context.cacheDir, DIRECTORY).apply { mkdirs() }
                val file = File(directory, name)
                val written = file.outputStream().use(write)
                if (written) FileProvider.getUriForFile(context, "${context.packageName}.files", file) else null
            } catch (_: IOException) {
                null
            }
        }

    /** Deletes what was shared last: part of removing the records from this phone. */
    fun clear(context: Context) {
        File(context.cacheDir, DIRECTORY).deleteRecursively()
    }

    /** The system share sheet for the file at [uri]. */
    fun chooser(
        uri: Uri,
        mimeType: String,
        title: String,
    ): Intent {
        val send =
            Intent(Intent.ACTION_SEND)
                .setType(mimeType)
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // The chooser passes the read grant on only for URIs in ClipData.
        send.clipData = ClipData.newRawUri(null, uri)
        return Intent.createChooser(send, title)
    }

    /** Opens the share sheet; false if it could not be opened. */
    fun share(
        context: Context,
        uri: Uri,
        mimeType: String,
        title: String,
    ): Boolean =
        try {
            context.startActivity(chooser(uri, mimeType, title))
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
}

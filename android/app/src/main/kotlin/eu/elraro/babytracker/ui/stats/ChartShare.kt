package eu.elraro.babytracker.ui.stats

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import eu.elraro.babytracker.ui.common.SharedFiles

/** Writes a chart image for [SharedFiles]. */
object ChartShare {
    const val MIME_TYPE = "image/png"
    private const val QUALITY = 100

    /** Writes [bitmap] as [name] (a PNG) and returns its shareable URI, or null if it could not be written. */
    suspend fun write(
        context: Context,
        bitmap: Bitmap,
        name: String = "sleep-chart.png",
    ): Uri? =
        try {
            SharedFiles.write(context, name) { bitmap.compress(Bitmap.CompressFormat.PNG, QUALITY, it) }
        } finally {
            bitmap.recycle()
        }
}

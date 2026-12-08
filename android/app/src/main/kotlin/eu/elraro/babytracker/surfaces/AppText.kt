package eu.elraro.babytracker.surfaces

import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.text.format.DateFormat
import androidx.appcompat.app.AppCompatDelegate
import eu.elraro.babytracker.R
import eu.elraro.babytracker.ui.common.Formatters
import java.time.Duration
import java.time.ZoneId
import java.util.Locale

/**
 * Text for what the app shows outside its screens (notifications, widget, tile), in the
 * language chosen in Settings. From Android 13 the system applies that language to the
 * application context; before, only to activities, so it is applied here.
 */
object AppText {
    fun context(base: Context): Context {
        val chosen = AppCompatDelegate.getApplicationLocales()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU || chosen.isEmpty) return base
        val config = Configuration(base.resources.configuration)
        config.setLocale(chosen[0])
        return base.createConfigurationContext(config)
    }

    fun formatters(
        context: Context,
        zone: ZoneId,
    ): Formatters {
        val locale: Locale = context.resources.configuration.locales[0]
        return Formatters(locale, DateFormat.is24HourFormat(context), zone)
    }

    /** "3 h 20 min" / "45 min", like the app's durations. */
    fun duration(
        context: Context,
        duration: Duration,
    ): String {
        val minutes = duration.toMinutes().coerceAtLeast(0)
        val hours = (minutes / MINUTES_PER_HOUR).toInt()
        val rest = (minutes % MINUTES_PER_HOUR).toInt()
        return if (hours > 0) {
            context.getString(R.string.duration_h_min, hours, rest)
        } else {
            context.getString(R.string.duration_min, rest)
        }
    }

    private const val MINUTES_PER_HOUR = 60
}

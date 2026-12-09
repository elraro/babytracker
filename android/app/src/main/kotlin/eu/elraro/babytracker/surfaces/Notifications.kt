package eu.elraro.babytracker.surfaces

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import eu.elraro.babytracker.MainActivity
import eu.elraro.babytracker.R

/** Channels, permission and posting. Every notification is local: no push service is involved. */
object Notifications {
    const val CHANNEL_SLEEP = "sleep"
    const val CHANNEL_REMINDERS = "reminders"
    const val CHANNEL_UPDATES = "updates"
    const val ID_UPDATE = 20
    const val ID_SLEEP = 1
    const val ID_BOTTLE_REMINDER = 2
    const val ID_SLEEP_REMINDER = 3

    /** Medicine reminders use this plus their slot (0 until [SurfaceSettings.MAX_MEDICINE_REMINDERS]). */
    const val ID_MEDICINE_REMINDER = 10

    /** (Re)creates the channels; their names follow the app's language. */
    fun createChannels(base: Context) {
        val context = AppText.context(base)
        val manager = base.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_SLEEP,
                context.getString(R.string.channel_sleep),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = context.getString(R.string.channel_sleep_description) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_REMINDERS,
                context.getString(R.string.channel_reminders),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = context.getString(R.string.channel_reminders_description) },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_UPDATES,
                context.getString(R.string.channel_updates),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = context.getString(R.string.channel_updates_description) },
        )
    }

    /** Whether the app may post: the runtime permission (Android 13+) and the user's switch. */
    fun allowed(context: Context): Boolean {
        val granted =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        return granted && NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    // The permission is checked by allowed() just before; lint cannot follow it there.
    @SuppressLint("MissingPermission")
    fun post(
        context: Context,
        id: Int,
        builder: NotificationCompat.Builder,
    ) {
        if (allowed(context)) NotificationManagerCompat.from(context).notify(id, builder.build())
    }

    fun cancel(
        context: Context,
        id: Int,
    ) {
        NotificationManagerCompat.from(context).cancel(id)
    }

    /** Opens the app on Today. */
    fun openApp(context: Context): PendingIntent =
        PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
            ),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}

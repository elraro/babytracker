package eu.elraro.babytracker.surfaces

import android.content.Context
import androidx.core.app.NotificationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.SleepKind
import eu.elraro.babytracker.domain.TimeSource
import javax.inject.Inject
import javax.inject.Singleton

/**
 * While a sleep is in progress: an ongoing, silent notification with the time asleep and a
 * "Woke up" button. It shows no name or notes, so it may appear on the lock screen.
 */
@Singleton
class SleepNotification
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val time: TimeSource,
    ) {
        fun update(state: SurfaceState) {
            val open = state.openSleep
            if (!state.ready || !state.settings.sleepNotification || open == null) {
                Notifications.cancel(context, Notifications.ID_SLEEP)
                return
            }
            val text = AppText.context(context)
            val formatters = AppText.formatters(text, time.zone())
            val title = if (open.sleepKind == SleepKind.NIGHT) R.string.notif_sleep_night else R.string.notif_sleep_nap
            val builder =
                NotificationCompat
                    .Builder(context, Notifications.CHANNEL_SLEEP)
                    .setSmallIcon(R.drawable.ic_stat_sleep)
                    .setContentTitle(text.getString(title))
                    .setContentText(text.getString(R.string.notif_sleep_since, formatters.time(open.startedAt)))
                    .setWhen(open.startedAt.toEpochMilli())
                    .setUsesChronometer(true)
                    .setShowWhen(true)
                    .setOngoing(true)
                    .setOnlyAlertOnce(true)
                    .setSilent(true)
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                    .setContentIntent(Notifications.openApp(context))
                    .addAction(
                        0,
                        text.getString(R.string.action_woke_up),
                        QuickActionReceiver.intent(context, QuickActionReceiver.ACTION_WAKE),
                    )
            Notifications.post(context, Notifications.ID_SLEEP, builder)
        }
    }

package eu.elraro.babytracker.surfaces

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import eu.elraro.babytracker.R
import eu.elraro.babytracker.domain.TimeSource
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Local reminders. Alarms are inexact on purpose (no exact-alarm permission): Android may
 * deliver them a few minutes late while the phone dozes, which is fine for a reminder.
 */
@Singleton
class Reminders
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val time: TimeSource,
    ) {
        private val alarms get() = context.getSystemService(AlarmManager::class.java)

        /** Replaces every pending alarm with [plan]. */
        fun schedule(plan: List<PlannedReminder>) {
            val manager = alarms ?: return
            ReminderKind.entries.forEach { manager.cancel(alarm(it)) }
            plan.forEach { manager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, it.at.toEpochMilli(), alarm(it.kind)) }
        }

        /** Removes reminders that no longer apply, e.g. after a bottle was logged. */
        fun withdraw(state: SurfaceState) {
            val now = time.now()
            if (!ReminderPlan.stillDue(ReminderKind.BOTTLE, state, now)) {
                Notifications.cancel(context, Notifications.ID_BOTTLE_REMINDER)
            }
            if (!ReminderPlan.stillDue(ReminderKind.SLEEP, state, now)) {
                Notifications.cancel(context, Notifications.ID_SLEEP_REMINDER)
            }
        }

        fun show(
            kind: ReminderKind,
            state: SurfaceState,
        ) {
            val text = AppText.context(context)
            val formatters = AppText.formatters(text, time.zone())
            val builder =
                NotificationCompat
                    .Builder(context, Notifications.CHANNEL_REMINDERS)
                    .setSmallIcon(R.drawable.ic_stat_reminder)
                    .setAutoCancel(true)
                    .setCategory(NotificationCompat.CATEGORY_REMINDER)
                    // Times and amounts stay off a locked screen.
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setContentIntent(Notifications.openApp(context))
            when (kind) {
                ReminderKind.BOTTLE -> {
                    val bottle = state.lastBottle ?: return
                    val since = Duration.between(bottle.startedAt, time.now())
                    builder
                        .setContentTitle(text.getString(R.string.notif_bottle_title, AppText.duration(text, since)))
                        .setContentText(
                            text.getString(
                                R.string.notif_bottle_text,
                                formatters.time(bottle.startedAt),
                                bottle.amountMl ?: 0,
                            ),
                        )
                    Notifications.post(context, Notifications.ID_BOTTLE_REMINDER, builder)
                }
                ReminderKind.SLEEP -> {
                    val estimate = state.nextSleep ?: return
                    val start = estimate.windowStart?.let(Instant::parse) ?: return
                    val end = estimate.windowEnd?.let(Instant::parse) ?: return
                    builder
                        .setContentTitle(text.getString(R.string.notif_sleep_window_title))
                        .setContentText(
                            text.getString(
                                R.string.notif_sleep_window_text,
                                formatters.time(start),
                                formatters.time(end),
                            ),
                        )
                    Notifications.post(context, Notifications.ID_SLEEP_REMINDER, builder)
                }
            }
        }

        private fun alarm(kind: ReminderKind): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                kind.ordinal,
                Intent(
                    context,
                    ReminderReceiver::class.java,
                ).setAction(ReminderReceiver.ACTION).putExtra(ReminderReceiver.KIND, kind.name),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
